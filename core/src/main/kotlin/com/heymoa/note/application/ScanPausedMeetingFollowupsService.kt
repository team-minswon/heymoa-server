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

    @Volatile
    private var lastDryRunSummary: List<Any>? = null

    operator fun invoke(): PausedMeetingFollowupScan {
        val now = clock.instant()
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
        return PausedMeetingFollowupScan(
            ran = true,
            dryRun = false,
            eligible = eligible.size,
            created = created,
            superseded = superseded,
            excluded = excluded,
        )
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
            eligible.groupingBy { minOf(BusinessDays.between(it.pausedAt, now), 10) }.eachCount().toSortedMap().wire(),
            listOf(
                utterances.percentile(50),
                utterances.percentile(90),
                utterances.lastOrNull() ?: 0,
            ).joinToString(","),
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
        return PausedMeetingFollowupScan(
            ran = true,
            dryRun = true,
            eligible = eligible.size,
            created = 0,
            superseded = 0,
            excluded = excluded,
        )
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

    private fun mailsPerUserDay(eligible: List<PausedMeetingCandidate>, now: Instant): String = eligible
        .mapNotNull { candidate ->
            val due = reminderDueAt(candidate.pausedAt)
            val sendAt = if (due.isBefore(now)) intoWindow(now) else due
            candidate.recipientUserId?.let { it to sendAt.atZone(SERVICE_ZONE).toLocalDate() }
        }
        .groupingBy { it }.eachCount().values
        .groupingBy { it }.eachCount().toSortedMap().wire()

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
