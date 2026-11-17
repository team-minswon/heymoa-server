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

    @Volatile
    private var lastFailures: Set<String> = emptySet()

    operator fun invoke(): Int {
        val now = clock.instant()
        metrics.autoEndUnrequested(
            followups.countAutoEndedWithoutAnalysis(now.minus(properties.autoEndAnalysisAlertAfter)),
        )
        val flag = flags.read()
        if (!flag.autoEndExecute || properties.dryRun) return 0
        var ended = 0
        val failures = mutableSetOf<String>()
        followups.findDueAutoEnds(now, properties.autoEndPerTick).forEach { ref ->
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
