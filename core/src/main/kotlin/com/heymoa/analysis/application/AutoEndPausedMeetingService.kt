package com.heymoa.analysis.application

import com.heymoa.note.application.FollowupFlagsHandler
import com.heymoa.note.application.FollowupRef
import com.heymoa.note.application.PausedMeetingFollowupHandler
import com.heymoa.note.application.PausedMeetingFollowupHandler.Locked
import com.heymoa.note.application.PausedMeetingFollowupHandler.NoteVerdict
import com.heymoa.note.application.PausedMeetingFollowupRepository
import com.heymoa.note.application.ResolveMeetingAnalysisRequesterHandler
import com.heymoa.note.application.dto.FollowupFlags
import com.heymoa.note.domain.AutoEndStatus
import com.heymoa.note.domain.FollowupMail
import com.heymoa.note.domain.FollowupMailStatus
import com.heymoa.note.domain.PausedMeetingFollowup
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.MeetingFollowupMetrics
import com.heymoa.shared.infra.MeetingFollowupProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * 중지된 회의를 기한에 시스템이 종료한다 (PRO-67 I18). 사용자 없이 노트를 닫는 첫 경로이고 되돌릴 수 없으므로 안전 규칙
 * (docs `state.md`)이 이 클래스의 중심이다. 종료 자체는 [EndMeetingHandler] 가 하고, 분석 접수는 기존 종료 이벤트 계기가 한다.
 *
 * - **DB 플래그(자동 종료 실행)가 켜지고 시험 모드가 아닐 때만** 돈다. 표에 행이 없으면 꺼짐이라 배포만으로는 종료가 일어나지 않는다.
 * - **리마인더가 `SENT`·`SKIPPED` 로 마감된 행만** 고른다. 기다리는 것은 마감이지 메일 성공이 아니다. 예고하지 않은 행은 마감 때
 *   이미 `SKIPPED(not_announced)` 로 닫혔다.
 * - 노트 → 후속 행 → (종료가 정리하는) 세션 순서로 잠근 안에서 전부 다시 본다. 닫기는 종료·더 새로운 녹음 세션·삭제 셋뿐이고,
 *   재개 시도 중·기능 꺼짐·허용 목록 밖·`eligible_since` 이전은 보류한다.
 * - **완충**: 최근 세션(READY 포함) 생성 + 24시간이 지금보다 뒤면 기한을 그만큼 한 번 미루고 이번 틱은 끝낸다. 행당 한 번이다.
 * - 분석 요청자를 지금 멤버로 풀 수 없으면 종료하지 않고 `SKIPPED(no_analysis_requester)` 다. 「분석 없이 종료」는 없다.
 * - 종료가 끝나면 같은 트랜잭션에서 안내 메일 단계를 `PENDING` 으로 연다. 메일의 결과는 종료를 되돌리지 않는다.
 */
@Service
class AutoEndPausedMeetingService(
    private val followups: PausedMeetingFollowupRepository,
    private val handler: PausedMeetingFollowupHandler,
    private val flags: FollowupFlagsHandler,
    private val requesters: ResolveMeetingAnalysisRequesterHandler,
    private val endMeetingHandler: EndMeetingHandler,
    private val properties: MeetingFollowupProperties,
    private val metrics: MeetingFollowupMetrics,
    private val productEvents: ProductEvents,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 지난 틱에 실패한 (행, 예외). 같은 행이 같은 이유로 계속 실패하면 매 틱 찍지 않고, 성공하거나 이유가 바뀌면 다시 찍는다. */
    @Volatile
    private var lastFailures: Set<String> = emptySet()

    /** 이번 틱에 종료한 노트 수. */
    operator fun invoke(): Int {
        val now = clock.instant()
        // 종료 완료와 분석 접수 완료의 차이. 플래그와 무관하게 센다 — 꺼도 앞서 종료한 노트의 접수 누락은 보여야 한다
        metrics.autoEndUnrequested(
            followups.countAutoEndedWithoutAnalysis(now.minus(properties.autoEndAnalysisAlertAfter)),
        )
        val flag = flags.read()
        if (!flag.autoEndExecute || properties.dryRun) return 0
        var ended = 0
        val failures = mutableSetOf<String>()
        followups.findDueAutoEnds(now, properties.autoEndPerTick).forEach { ref ->
            // 커밋이 끝난 뒤에 센다 — execute 가 돌아왔으면 커밋된 것이다
            runCatching {
                withLogContext(LogContext.NOTE_ID to ref.noteId) {
                    transactionTemplate.execute { endOne(ref, flag, now) }
                }
            }
                .onSuccess { if (it == true) ended++ }
                .onFailure {
                    val key = "${ref.id}:${it.javaClass.simpleName}"
                    failures += key
                    if (key in lastFailures) return@onFailure
                    log.warn(
                        "회의 자동 종료 실패: noteId={}, followupId={}, exception={}",
                        ref.noteId,
                        ref.id,
                        it.javaClass.simpleName,
                    )
                }
        }
        lastFailures = failures
        if (ended > 0) log.info("회의 자동 종료 틱 완료: count={}", ended)
        return ended
    }

    private fun endOne(ref: FollowupRef, flag: FollowupFlags, now: Instant): Boolean {
        val locked = handler.lock(ref) ?: return false
        val row = locked.row
        val due = row.autoEndStatus == AutoEndStatus.PENDING && !row.reminder.isOpen && !row.autoEndDueAt.isAfter(now)
        if (row.isClosed || !due) return false
        if (row.autoEndAnnounced != true) return skip(locked, PausedMeetingFollowup.NOT_ANNOUNCED, now)
        when (val verdict = handler.noteVerdict(locked, FollowupMail.REMINDER)) {
            is NoteVerdict.Close -> return false.also { handler.close(locked, verdict.reason, now) }
            is NoteVerdict.Hold -> return hold(verdict.reason)
            NoteVerdict.Proceed -> Unit
        }
        if (!handler.canAutoEnd(locked.workspaceId, flag)) return hold(MeetingFollowupMetrics.HOLD_OUTSIDE_ALLOWLIST)
        if (flag.eligibleSince?.let { row.pausedAt.isBefore(it) } == true) {
            return hold(MeetingFollowupMetrics.HOLD_BEFORE_ELIGIBLE_SINCE)
        }
        val graceUntil = handler.sessionState(locked).latestSessionCreatedAt?.plus(properties.autoEndGrace)
        if (row.autoEndGraceAt == null && graceUntil != null && graceUntil.isAfter(now)) {
            followups.update(row.graced(graceUntil), now)
            afterCommit {
                log.info("회의 자동 종료 미룸: noteId={}, followupId={}, reason=recent_session", row.noteId, row.id)
            }
            return false
        }
        // 접수를 잡을 때 분석 접수 경로가 한 번 더 푼다. 여기서는 종료할지를 정한다
        val requester = requesters.peek(locked.note)
            ?: return skip(locked, PausedMeetingFollowup.NO_ANALYSIS_REQUESTER, now)

        endMeetingHandler.end(locked.note)
        followups.update(row.autoEnded(now, now), now)
        afterCommit {
            metrics.autoEnded()
            log.info("회의 자동 종료 완료: noteId={}, followupId={}", row.noteId, row.id)
        }
        productEvents.record(
            ProductEvent(
                ProductEventName.MEETING_AUTO_ENDED,
                requester,
                locked.workspaceId,
                mapOf(
                    "idle_days" to PausedMeetingFollowup.idleDays(row.pausedAt, now),
                    "reminded" to (row.reminder.status == FollowupMailStatus.SENT),
                ),
            ),
        )
        return true
    }

    private fun skip(locked: Locked, reason: String, now: Instant): Boolean {
        followups.update(locked.row.autoEndSkipped(reason), now)
        handler.autoEndSkipped(locked.row, reason)
        return false
    }

    private fun hold(reason: String): Boolean {
        metrics.autoEndHeld(reason)
        return false
    }
}
