package com.heymoa.note.application

import com.heymoa.note.application.PausedMeetingFollowupHandler.NoteVerdict
import com.heymoa.note.application.PausedMeetingFollowupHandler.RecipientVerdict
import com.heymoa.note.application.dto.FollowupFlags
import com.heymoa.note.domain.FollowupMail
import com.heymoa.note.domain.FollowupMailStatus
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.infra.MeetingFollowupMetrics
import com.heymoa.shared.infra.MeetingFollowupProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

@Service
class QueuePausedMeetingMailsService(
    private val followups: PausedMeetingFollowupRepository,
    private val handler: PausedMeetingFollowupHandler,
    private val flags: FollowupFlagsHandler,
    private val outbox: OutboxEventRepository,
    private val properties: MeetingFollowupProperties,
    private val metrics: MeetingFollowupMetrics,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailures: Set<String> = emptySet()

    operator fun invoke(): Int {
        val now = clock.instant()
        val flag = flags.read()
        if (!flag.reminderProduce || properties.dryRun) return 0
        var queued = 0
        val failures = mutableSetOf<String>()
        FollowupMail.entries.forEach { kind ->
            followups.findStaleQueued(kind, now.minus(properties.queueRetryDeadline), properties.intakePerTick)
                .forEach { ref -> perRow(ref, kind, failures) { expire(ref, kind, now, flag) } }
            followups.findDueMails(kind, now, properties.intakePerTick)
                .forEach { ref -> if (perRow(ref, kind, failures) { queue(ref, kind, now, flag) } == true) queued++ }
        }
        lastFailures = failures
        if (queued > 0) log.info("중지 회의 메일 접수 완료: count={}", queued)
        return queued
    }

    private fun <T> perRow(ref: FollowupRef, kind: FollowupMail, failures: MutableSet<String>, block: () -> T): T? =
        runCatching { transactionTemplate.execute { block() } }.onFailure {
            val key = "${ref.id}:$kind:${it.javaClass.simpleName}"
            failures += key
            if (key in lastFailures) return@onFailure
            log.warn(
                "중지 회의 메일 접수 실패: noteId={}, followupId={}, kind={}, exception={}",
                ref.noteId,
                ref.id,
                PausedMeetingFollowupHandler.mailKind(kind),
                it.javaClass.simpleName,
            )
        }.getOrNull()

    private fun queue(ref: FollowupRef, kind: FollowupMail, now: Instant, flag: FollowupFlags): Boolean {
        val locked = handler.lock(ref) ?: return false
        val mail = locked.row.mail(kind) ?: return false
        val due = mail.nextAttemptAt
        if (locked.row.isClosed || !mail.isOpen || mail.queuedAt != null || due == null ||
            due.isAfter(now)
        ) {
            return false
        }
        when (val verdict = handler.noteVerdict(locked, kind)) {
            is NoteVerdict.Close -> return false.also { handler.close(locked, verdict.reason, now) }
            is NoteVerdict.Hold -> return false.also { held(kind, verdict.reason) }
            NoteVerdict.Proceed -> Unit
        }
        if (!properties.allows(locked.workspaceId)) {
            held(kind, MeetingFollowupMetrics.HOLD_OUTSIDE_ALLOWLIST)
            return false
        }
        val recipient = handler.recipient(locked, kind)
        if (recipient is RecipientVerdict.Skip) {
            handler.settle(locked, kind, FollowupMailStatus.SKIPPED, recipient.reason, now, flag)
            return false
        }
        // DB 정밀도(마이크로초)로 자릅니다. 소비자는 메시지의 표식과 행의 표식이 같을 때만 처리합니다
        val queuedAt = now.truncatedTo(ChronoUnit.MICROS)
        followups.update(locked.row.withMail(kind, mail.queued(queuedAt)), now)
        val event = outbox.save(
            OutboxEvent.of(
                eventType = eventType(kind).name,
                aggregateId = locked.row.id,
                groupKey = locked.row.noteId,
                payload = mapOf(NOTE_ID to locked.row.noteId, QUEUED_AT to queuedAt.toString()),
                now = now,
            ),
        )
        val mailKind = PausedMeetingFollowupHandler.mailKind(kind)
        afterCommit {
            metrics.mailQueued(mailKind.name)
            log.info(
                "중지 회의 메일 접수 완료: noteId={}, followupId={}, kind={}, eventId={}",
                locked.row.noteId,
                locked.row.id,
                mailKind,
                event.id,
            )
        }
        return true
    }

    private fun expire(ref: FollowupRef, kind: FollowupMail, now: Instant, flag: FollowupFlags) {
        val locked = handler.lock(ref) ?: return
        val mail = locked.row.mail(kind) ?: return
        val queuedAt = mail.queuedAt ?: return
        if (locked.row.isClosed || !mail.isOpen || !queuedAt.isBefore(now.minus(properties.queueRetryDeadline))) return
        handler.settle(locked, kind, FollowupMailStatus.SKIPPED, MeetingFollowupMetrics.SKIP_DELIVERY_FAILED, now, flag)
    }

    private fun held(kind: FollowupMail, reason: String) {
        metrics.mailHeld(PausedMeetingFollowupHandler.mailKind(kind).name, reason)
    }

    companion object {
        const val NOTE_ID = "noteId"
        const val QUEUED_AT = "queuedAt"

        fun eventType(kind: FollowupMail): NoteOutboxEvent = when (kind) {
            FollowupMail.REMINDER -> NoteOutboxEvent.PAUSED_MEETING_REMINDER_REQUESTED
            FollowupMail.NOTICE -> NoteOutboxEvent.MEETING_AUTO_END_NOTICE_REQUESTED
        }
    }
}
