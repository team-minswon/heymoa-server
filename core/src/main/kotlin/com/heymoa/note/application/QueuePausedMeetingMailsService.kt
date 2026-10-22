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

/**
 * 중지 회의 메일(리마인더·자동 종료 안내)을 아웃박스에 접수한다 (PRO-67 I17·I30). 보내는 것은 큐 소비자다.
 *
 * - **DB 플래그(리마인더 생산)를 틱마다 읽는다.** 표에 행이 없으면 설정 기본값(꺼짐)이고, 시험 모드(`meeting-followup.dry-run`, 기본
 *   참)이면 아무것도 하지 않는다. 그래서 배포만으로는 접수가 일어나지 않는다.
 * - 다음 시도 시각이 온 행을 **가장 오래 기다린 행부터** 잠금 없이 읽고(틱당 상한), 행마다 트랜잭션에서 노트 → 행 순서로 잠근 뒤
 *   재판정한다. 닫을 것은 닫고, 재개 시도 중·허용 목록 밖은 보류(행을 바꾸지 않음), 수신자 영구 사유면 건너뜀으로 마감한다.
 * - 접수 표식이 [MeetingFollowupProperties.queueRetryDeadline] 보다 오래된 행(큐 재배달을 다 쓰고 DLQ 로 갔거나 사라진 메시지)은
 *   `delivery_failed` 로 마감한다.
 */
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

    /** 지난 틱에 실패한 (행, 메일, 예외). 같은 행이 같은 이유로 계속 실패하면 매 틱 찍지 않고, 성공하거나 이유가 바뀌면 다시 찍는다. */
    @Volatile
    private var lastFailures: Set<String> = emptySet()

    /** 이번 틱에 접수한 메일 수. 꺼져 있으면 0 이다. */
    operator fun invoke(): Int {
        val now = clock.instant()
        val flag = flags.read()
        if (!flag.reminderProduce || properties.dryRun) return 0
        var queued = 0
        val failures = mutableSetOf<String>()
        FollowupMail.entries.forEach { kind ->
            followups.findStaleQueued(kind, now.minus(properties.queueRetryDeadline), properties.intakePerTick)
                .forEach { ref -> perRow(ref, kind, failures) { expire(ref, kind, now, flag) } }
            // 커밋이 끝난 뒤에 센다 — 커밋이 실패한 행을 접수 건수에 넣지 않는다
            followups.findDueMails(kind, now, properties.intakePerTick)
                .forEach { ref -> if (perRow(ref, kind, failures) { queue(ref, kind, now, flag) } == true) queued++ }
        }
        lastFailures = failures
        if (queued > 0) log.info("중지 회의 메일 접수 완료: count={}", queued)
        return queued
    }

    /** 한 행의 실패가 틱의 나머지 행을 막지 않게 한다. 행은 그대로라 다음 틱이 다시 읽는다. 커밋까지 끝나야 [block] 의 결과를 돌려준다. */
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
        // DB 정밀도(마이크로초)로 자른다. 소비자는 메시지의 표식과 행의 표식이 같을 때만 처리한다
        val queuedAt = now.truncatedTo(ChronoUnit.MICROS)
        followups.update(locked.row.withMail(kind, mail.queued(queuedAt)), now)
        val event = outbox.save(
            OutboxEvent.of(
                eventType = eventType(kind).name,
                aggregateId = locked.row.id,
                groupKey = locked.row.noteId,
                // 식별자와 접수 표식만 싣는다. 수신자·제목은 소비자가 다시 읽는다
                payload = mapOf(NOTE_ID to locked.row.noteId, QUEUED_AT to queuedAt.toString()),
                now = now,
            ),
        )
        val mailKind = PausedMeetingFollowupHandler.mailKind(kind)
        afterCommit {
            metrics.mailQueued(mailKind.name)
            // eventId 가 이 행과 큐 메시지·소비자 로그를 잇는다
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
