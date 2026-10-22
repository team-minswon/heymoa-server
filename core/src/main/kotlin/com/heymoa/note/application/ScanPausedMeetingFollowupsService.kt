package com.heymoa.note.application

import com.heymoa.note.application.dto.NewPausedMeetingFollowup
import com.heymoa.note.application.dto.PausedMeetingCandidate
import com.heymoa.note.application.dto.PausedMeetingFollowupScan
import com.heymoa.note.domain.BusinessDays
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.infra.MeetingFollowupMetrics
import com.heymoa.shared.infra.MeetingFollowupProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

/**
 * 중지 한 번마다 후속 행 하나를 만든다 (PRO-67-I16). 중지 트랜잭션(녹음 정지·워치독 핫패스)에 리스너를 달지 않고 스캔으로 만든다 —
 * 리스너가 던지면 그 트랜잭션이 롤백되고, 켜기 전 중지분을 위해 어차피 스캔이 필요하다.
 *
 * - 리마인더 생산 플래그(DB)를 틱마다 읽는다. 꺼져 있으면 아무것도 하지 않는다 — 재시작 없이 다음 틱에 멈춘다.
 * - 시험 모드면 행을 만들지 않고 후보·기한 계산을 운영자 로그와 지표로만 남긴다. 공개 필드는 행에서 읽으므로 새지 않는다.
 * - 중지 시각은 녹음이 시작된 마지막 세션의 `ended_at` 이다. 워치독 중지는 닫은 시각이라 마지막 하트비트보다 75~105초 늦지만
 *   그대로 쓴다 — 기한이 1영업일 단위라 그 차이는 결과를 바꾸지 않고, `MeetingAxis.abandonedUntil` 에 맞추면 리스 열을 더 읽어야 한다.
 * - 시험 워크스페이스(`app.metrics.test-workspace-ids`)의 노트는 후보에서 뺀다. 운영검증 도구가 중지로 남긴 노트가 메일·자동 종료
 *   대상이 되지 않게 하는 쪽이 안전하다.
 */
@Service
class ScanPausedMeetingFollowupsService(
    private val repository: PausedMeetingFollowupRepository,
    private val flags: FollowupFlagsHandler,
    private val properties: MeetingFollowupProperties,
    private val metrics: MeetingFollowupMetrics,
    private val testTraffic: TestTraffic,
    private val requesters: ResolveMeetingAnalysisRequesterHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 시험 모드 요약이 바뀔 때만 적는다. 매 분 같은 줄이 쌓이지 않게 한다. */
    @Volatile
    private var lastDryRunSummary: List<Any>? = null

    operator fun invoke(): PausedMeetingFollowupScan {
        val now = clock.instant()
        // 플래그와 무관하게 센다 — 소비를 꺼도 큐에 남은 행은 보여야 한다
        val backlog = repository.reminderBacklog(now, now.minus(properties.queueRetryDeadline))
        metrics.backlog(backlog.overdueCount, backlog.oldestDueAt, backlog.staleQueuedCount)
        val flag = flags.read()
        val result = when {
            !flag.reminderProduce -> PausedMeetingFollowupScan.OFF

            properties.dryRun ->
                simulate(now, flag.eligibleSince ?: BusinessDays.plus(now, -properties.eligibleSinceBusinessDays))

            else -> produce(now, flags.fixEligibleSince(now))
        }
        metrics.scanSucceeded(now)
        return result
    }

    private fun produce(now: Instant, eligibleSince: Instant): PausedMeetingFollowupScan {
        // 트랜잭션이 없어 문장마다 커밋된다. 뒤에서 실패해도 이미 커밋된 닫기·생성이 지표와 요약에서 빠지지 않게 문장마다 센다
        val superseded = repository.closeSuperseded(now)
        metrics.closed(MeetingFollowupMetrics.CLOSE_SUPERSEDED, superseded)
        var created = 0
        val (eligible, excluded) = try {
            partition(repository.findCandidates(), eligibleSince).also { (eligible, excluded) ->
                metrics.excluded(excluded)
                eligible.forEach {
                    if (repository.insertIfAbsent(newRow(it), now) == 1) {
                        created++
                        metrics.created(1)
                    }
                }
            }
        } finally {
            if (created > 0 || superseded > 0) {
                log.info("중지 회의 후속 행 스캔 완료: createdCount={}, supersededCount={}", created, superseded)
            }
        }
        return PausedMeetingFollowupScan(true, false, eligible.size, created, superseded, excluded)
    }

    private fun simulate(now: Instant, eligibleSince: Instant): PausedMeetingFollowupScan {
        val candidates = repository.findCandidates()
        val (eligible, excluded) = partition(candidates, eligibleSince)
        val users = eligible.mapNotNull { it.recipientUserId }.toSet()
        metrics.excluded(excluded)
        metrics.dryRun(eligible.size, users.size)

        val inScope = candidates.filter {
            exclusion(it, eligibleSince) !in setOf(
                MeetingFollowupMetrics.EXCLUDE_TEST_WORKSPACE,
                MeetingFollowupMetrics.EXCLUDE_OUTSIDE_ALLOWLIST,
            )
        }
        val utterances = inScope.map { it.utteranceCount }.sorted()
        val summary = listOf<Any>(
            eligible.size,
            users.size,
            excluded.toSortedMap().wire(),
            // 10 은 「10영업일 이상」이다
            eligible.groupingBy { minOf(BusinessDays.between(it.pausedAt, now), 10) }.eachCount().toSortedMap().wire(),
            listOf(
                utterances.percentile(50),
                utterances.percentile(90),
                utterances.lastOrNull() ?: 0,
            ).joinToString(","),
            // 자동 분석·자동 종료와 같은 해소기로 센다(APP-1306). 시험 모드에서만 후보마다 푼다
            eligible.count { requesters.peek(it.noteId) == null },
            mailsPerUserDay(eligible, now),
            resumeConflictRates(now),
        )
        if (summary != lastDryRunSummary) {
            log.info(
                "중지 회의 후속 시험 계산 완료: candidateCount={}, userCount={}, excluded={}, elapsedBusinessDays={}, " +
                    "utterancesP50P90Max={}, requesterNotMemberCount={}, mailsPerUserDay={}, resumeAfterDeadlineRate={}",
                *summary.toTypedArray(),
            )
            lastDryRunSummary = summary
        }
        return PausedMeetingFollowupScan(true, true, eligible.size, 0, 0, excluded)
    }

    private fun partition(
        candidates: List<PausedMeetingCandidate>,
        eligibleSince: Instant,
    ): Pair<List<PausedMeetingCandidate>, Map<String, Long>> {
        val reasons = candidates.associateWith { exclusion(it, eligibleSince) }
        val excluded = reasons.values.filterNotNull().groupingBy { it }.eachCount().mapValues { it.value.toLong() }
        return reasons.filterValues { it == null }.keys.toList() to excluded
    }

    private fun exclusion(candidate: PausedMeetingCandidate, eligibleSince: Instant): String? = when {
        testTraffic.of { candidate.workspaceId } == Traffic.TEST -> MeetingFollowupMetrics.EXCLUDE_TEST_WORKSPACE

        properties.workspaces.isNotEmpty() && candidate.workspaceId !in properties.workspaces ->
            MeetingFollowupMetrics.EXCLUDE_OUTSIDE_ALLOWLIST

        candidate.utteranceCount < properties.minUtterances -> MeetingFollowupMetrics.EXCLUDE_LOW_UTTERANCES

        candidate.pausedAt.isBefore(eligibleSince) -> MeetingFollowupMetrics.EXCLUDE_BEFORE_ELIGIBLE_SINCE

        else -> null
    }

    /** 기한은 만들 때 한 번 계산해 저장한다. 재시작해도 지금 시각에서 다시 더하지 않는다. */
    private fun newRow(candidate: PausedMeetingCandidate) = NewPausedMeetingFollowup(
        noteId = candidate.noteId,
        pauseSessionId = candidate.pauseSessionId,
        pausedAt = candidate.pausedAt,
        recipientUserId = candidate.recipientUserId,
        reminderDueAt = reminderDueAt(candidate.pausedAt),
        baseAutoEndDueAt = BusinessDays.plus(candidate.pausedAt, properties.autoEndBusinessDays),
    )

    private fun reminderDueAt(pausedAt: Instant): Instant =
        intoWindow(BusinessDays.plus(pausedAt, properties.reminderBusinessDays))

    private fun intoWindow(at: Instant) =
        BusinessDays.intoWindow(at, properties.sendWindowStart, properties.sendWindowEnd, properties.deferredSendTime)

    /**
     * 사용자별 하루 메일 시뮬레이션. 기한이 이미 지난 리마인더는 지금(허용 시간에 맞춘 시각) 나간다고 본다 — 켜는 날 몰리는 것이 보인다.
     * 「하루 n통 받는 (사용자, 날짜) 수」를 `n:수` 로 적는다.
     */
    private fun mailsPerUserDay(eligible: List<PausedMeetingCandidate>, now: Instant): String = eligible
        .mapNotNull { candidate ->
            val due = reminderDueAt(candidate.pausedAt)
            val sendAt = if (due.isBefore(now)) intoWindow(now) else due
            candidate.recipientUserId?.let { it to sendAt.atZone(SERVICE_ZONE).toLocalDate() }
        }
        .groupingBy { it }.eachCount().values
        .groupingBy { it }.eachCount().toSortedMap().wire()

    /**
     * 기한 시나리오(1·2·3·5영업일)별로, 최근 중지 중 그 기한이 지난 뒤에야 재개된 비율. 그 기한에 자동 종료했다면 이어 쓰려던 회의를
     * 막았을 비율이다.
     */
    private fun resumeConflictRates(now: Instant): String {
        val gaps = repository.findPauseResumeGaps(now.minus(properties.dryRunLookback))
        if (gaps.isEmpty()) return "none"
        return CONFLICT_SCENARIOS.joinToString(",") { days ->
            val late = gaps.count { gap ->
                gap.resumedAt?.let { !it.isBefore(BusinessDays.plus(gap.pausedAt, days)) } == true
            }
            "$days:${"%.3f".format(late.toDouble() / gaps.size)}"
        }
    }

    private fun List<Long>.percentile(p: Int): Long = if (isEmpty()) 0 else this[(size - 1) * p / 100]

    private fun Map<*, *>.wire(): String = if (isEmpty()) {
        "none"
    } else {
        entries.joinToString(",") {
            "${it.key}:${it.value}"
        }
    }

    companion object {
        private val CONFLICT_SCENARIOS = listOf(1, 2, 3, 5)
    }
}
