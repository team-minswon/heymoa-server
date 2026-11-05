package com.heymoa.note.application

import com.heymoa.note.application.PausedMeetingFollowupHandler.Locked
import com.heymoa.note.application.PausedMeetingFollowupHandler.NoteVerdict
import com.heymoa.note.application.PausedMeetingFollowupHandler.RecipientVerdict
import com.heymoa.note.application.dto.FollowupFlags
import com.heymoa.note.domain.BusinessDays
import com.heymoa.note.domain.FollowupMail
import com.heymoa.note.domain.FollowupMailStatus
import com.heymoa.note.domain.PausedMeetingFollowup
import com.heymoa.notification.application.MailUnsubscribeHandler
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.MeetingFollowupMetrics
import com.heymoa.shared.infra.MeetingFollowupProperties
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 큐에서 받은 중지 회의 메일 한 통. [queuedAt] 은 접수 표식이다 — 행의 표식과 다르면 이미 처리된 중복 배달이다.
 * [eventId] 는 아웃박스 행 id 로, 접수 로그·큐 처리 로그와 이 소비 로그를 잇는 데만 쓴다.
 */
data class SendPausedMeetingMailCommand(
    val kind: FollowupMail,
    val followupId: String,
    val noteId: String,
    val queuedAt: Instant,
    val eventId: Long? = null,
)

/**
 * 중지 회의 메일 한 통을 보내기 직전에 전부 다시 확인하고 보낸다 (PRO-67 I17·I30). 트랜잭션 하나이고 잠금 순서는
 * **노트 → 후속 행 → 하루 상한 카운터**다. SES 왕복 동안 트랜잭션을 쥔다(초대 소비자와 같다).
 *
 * 1. 행이 열려 있고 `PENDING` 이고 이 메시지의 접수 표식인가 — 아니면 버린다(중복 배달)
 * 2. 노트: 종료·더 새로운 녹음 세션이면 닫고, 재개 시도 중이면 표식만 지워 보류한다(안내 메일은 노트를 보지 않는다)
 * 3. DB 플래그(리마인더 소비)·시험 모드 아님·허용 목록: 아니면 **보내지 않고 이월**(`feature_off`). 그래서 생산을 꺼도 쌓인
 *    메시지가 나가지 않는다
 * 4. 수신자: 이메일·현재 멤버·사용자 설정. 영구 사유면 건너뜀으로 마감
 * 5. 발송 허용 시간: 밖이면 이월(`outside_window`)
 * 6. 하루 상한 예약: 넘으면 **건너뛰지 않고** 다음 영업일 10시로 이월(`daily_cap`). 건너뛰면 예고 없이 자동 종료되는 회의가 생긴다
 * 7. 리마인더면 자동 종료 예고를 판정하고 보낸 뒤 마감한다
 *
 * 표식은 **보낸 뒤에 찍는다.** SES 가 받은 뒤 커밋 전에 죽으면 드물게 두 통이 나갈 수 있고 그것을 허용한다(먼저 찍으면 누락된다).
 * SES 거절은 받는 주소 탓(`recipient_invalid`, 건너뜀으로 마감하고 던지지 않는다)과 요청·내용 탓(`request_or_content_rejected`,
 * 우리 쪽 결함이라 지표를 따로 올리고 던져 롤백한다 — 예약도 돌아간다)으로 나눈다.
 */
@Service
class SendPausedMeetingMailService(
    private val handler: PausedMeetingFollowupHandler,
    private val followups: PausedMeetingFollowupRepository,
    private val flags: FollowupFlagsHandler,
    private val cap: MailDailyCapPort,
    private val unsubscribe: MailUnsubscribeHandler,
    private val workspaces: WorkspaceRepository,
    private val emailSendPort: EmailSendPort,
    private val properties: MeetingFollowupProperties,
    private val metrics: MeetingFollowupMetrics,
    private val mailMetrics: MailMetrics,
    private val productEvents: ProductEvents,
    private val web: WebProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: SendPausedMeetingMailCommand) {
        val kind = command.kind
        val now = clock.instant()
        val locked = handler.lock(FollowupRef(command.followupId, command.noteId))
        val mail = locked?.row?.mail(kind)
        if (locked == null || mail == null || locked.row.isClosed || !mail.isOpen ||
            mail.queuedAt != command.queuedAt
        ) {
            log.info(
                "중지 회의 메일 발송 건너뜀: noteId={}, followupId={}, kind={}, eventId={}, reason=already_handled",
                command.noteId,
                command.followupId,
                PausedMeetingFollowupHandler.mailKind(kind),
                command.eventId,
            )
            return
        }
        when (val verdict = handler.noteVerdict(locked, kind)) {
            is NoteVerdict.Close -> return handler.close(locked, verdict.reason, now)
            is NoteVerdict.Hold -> return hold(locked, kind, verdict.reason, now)
            NoteVerdict.Proceed -> Unit
        }
        val flag = flags.read()
        if (!flag.reminderConsume || properties.dryRun || !properties.allows(locked.workspaceId)) {
            return defer(
                locked,
                kind,
                now.plus(properties.featureOffRetry),
                MeetingFollowupMetrics.DEFER_FEATURE_OFF,
                now,
            )
        }
        val user = when (val recipient = handler.recipient(locked, kind)) {
            is RecipientVerdict.Skip -> {
                handler.settle(locked, kind, FollowupMailStatus.SKIPPED, recipient.reason, now, flag)
                return
            }

            is RecipientVerdict.Ok -> recipient.user
        }
        val window = BusinessDays.intoWindow(
            now,
            properties.sendWindowStart,
            properties.sendWindowEnd,
            properties.deferredSendTime,
        )
        if (window != now) return defer(locked, kind, window, MeetingFollowupMetrics.DEFER_OUTSIDE_WINDOW, now)
        val userId = requireNotNull(user.id)
        val today = now.atZone(SERVICE_ZONE).toLocalDate()
        if (!cap.reserve(userId, PausedMeetingFollowupHandler.CAP_GROUP, today, properties.dailyMailCap)) {
            val next = BusinessDays.nextBusinessDayAt(now, properties.deferredSendTime)
            return defer(locked, kind, next, MeetingFollowupMetrics.DEFER_DAILY_CAP, now)
        }

        val announced = kind == FollowupMail.REMINDER && handler.announces(locked, flag)
        val email = email(locked, kind, user, now, announced)
        try {
            emailSendPort.send(email)
        } catch (e: EmailRejectedException) {
            rejected(locked, kind, e, flag, announced, now, userId)
            return
        } catch (e: Exception) {
            // 실패 줄은 SesEmailSender 가 referenceId(=followupId)로 한 번 남긴다. 여기서는 세기만 하고 던진다
            mailMetrics.failed(email.kind)
            throw e
        }
        // SES 는 이미 받았다. 마감 커밋이 실패하면 재배달이 한 통 더 보낼 수 있다(표식은 보낸 뒤에 찍는다)
        mailMetrics.sent(email.kind)
        handler.settle(locked, kind, FollowupMailStatus.SENT, null, now, flag, announced)
        afterCommit {
            log.info(
                "중지 회의 메일 발송 완료: noteId={}, followupId={}, kind={}, eventId={}, userId={}, idleDays={}, " +
                    "announced={}, late={}",
                locked.row.noteId,
                locked.row.id,
                email.kind,
                command.eventId,
                userId,
                PausedMeetingFollowup.idleDays(locked.row.pausedAt, now),
                announced,
                // 늦은 리마인더(행이 생길 때 이미 기한이 지남)인가. 제품 사건의 `late` 와 같은 판정입니다
                kind == FollowupMail.REMINDER && locked.row.createdAt.isAfter(locked.row.reminderDueAt),
            )
        }
        productEvents.record(sentEvent(locked, kind, userId, now))
    }

    private fun email(locked: Locked, kind: FollowupMail, user: User, now: Instant, announced: Boolean): EmailMessage {
        val row = locked.row
        val workspaceName = requireNotNull(workspaces.findById(locked.workspaceId)) { "워크스페이스가 없습니다." }.name
        val noteUrl = WebLinks.fromMail(
            WebLinks.note(web.baseUrl, locked.workspaceId, row.noteId),
            PausedMeetingFollowupHandler.mailKind(kind),
        )
        val language = mailLanguage(user.language)
        val links =
            unsubscribe.links(requireNotNull(user.id), PausedMeetingFollowupHandler.notificationKind(kind), language)
        val settingsUrl =
            WebLinks.fromMail(WebLinks.notificationSettings(web.baseUrl), PausedMeetingFollowupHandler.mailKind(kind))
        return when (kind) {
            FollowupMail.REMINDER -> PausedMeetingReminderEmail(
                followupId = row.id,
                to = user.email,
                workspaceName = workspaceName,
                noteTitle = locked.note.title,
                pausedAt = row.pausedAt,
                idleDays = PausedMeetingFollowup.idleDays(row.pausedAt, now),
                // 보내는 시점에 확정한 최종 기한. 이 뒤로는 뒤로만 움직여 메일이 말한 시각보다 일찍 종료되지 않는다
                autoEndAt = if (announced) maxOf(row.autoEndDueAt, handler.autoEndFloor(now)) else null,
                noteUrl = noteUrl,
                unsubscribe = links,
                settingsUrl = settingsUrl,
                language = language,
            )

            FollowupMail.NOTICE -> MeetingAutoEndNoticeEmail(
                followupId = row.id,
                to = user.email,
                workspaceName = workspaceName,
                noteTitle = locked.note.title,
                pausedAt = row.pausedAt,
                endedAt = requireNotNull(row.autoEndedAt) { "자동 종료 시각이 없는 안내 행입니다." },
                businessDays = properties.autoEndBusinessDays,
                noteUrl = noteUrl,
                unsubscribe = links,
                settingsUrl = settingsUrl,
                language = language,
            )
        }
    }

    private fun rejected(
        locked: Locked,
        kind: FollowupMail,
        e: EmailRejectedException,
        flag: FollowupFlags,
        announced: Boolean,
        now: Instant,
        userId: String,
    ) {
        val mailKind = PausedMeetingFollowupHandler.mailKind(kind)
        mailMetrics.failed(mailKind)
        if (!e.byRecipient) {
            // 거절 줄(errorCode)은 SesEmailSender 가 referenceId(=followupId)로 한 번 남긴다
            metrics.mailRejected(mailKind.name, MeetingFollowupMetrics.REJECT_REQUEST_OR_CONTENT)
            throw e
        }
        metrics.mailRejected(mailKind.name, MeetingFollowupMetrics.REJECT_RECIPIENT_INVALID)
        // 던지지 않고 마감하므로 보내지 못한 예약을 돌린다
        cap.release(userId, PausedMeetingFollowupHandler.CAP_GROUP, now.atZone(SERVICE_ZONE).toLocalDate())
        handler.settle(
            locked,
            kind,
            FollowupMailStatus.SKIPPED,
            MeetingFollowupMetrics.SKIP_RECIPIENT_INVALID,
            now,
            flag,
            announced,
        )
    }

    /** 이월. 마감하지 않고 다음 시도 시각만 옮긴다. 메시지는 소비된 것으로 끝나고 접수 틱이 그 시각에 다시 접수한다. */
    private fun defer(locked: Locked, kind: FollowupMail, until: Instant, reason: String, now: Instant) {
        val mail = requireNotNull(locked.row.mail(kind))
        followups.update(locked.row.withMail(kind, mail.deferred(until, reason)), now)
        afterCommit {
            metrics.mailDeferred(PausedMeetingFollowupHandler.mailKind(kind).name, reason)
            log.info(
                "중지 회의 메일 이월 완료: noteId={}, followupId={}, kind={}, reason={}",
                locked.row.noteId,
                locked.row.id,
                PausedMeetingFollowupHandler.mailKind(kind),
                reason,
            )
        }
    }

    /** 보류. 행은 그대로 두고 접수 표식만 지워 다음 틱이 다시 판정하게 한다. */
    private fun hold(locked: Locked, kind: FollowupMail, reason: String, now: Instant) {
        val mail = requireNotNull(locked.row.mail(kind))
        followups.update(locked.row.withMail(kind, mail.released()), now)
        afterCommit {
            metrics.mailHeld(PausedMeetingFollowupHandler.mailKind(kind).name, reason)
            log.info(
                "중지 회의 메일 보류 완료: noteId={}, followupId={}, kind={}, reason={}",
                locked.row.noteId,
                locked.row.id,
                PausedMeetingFollowupHandler.mailKind(kind),
                reason,
            )
        }
    }

    private fun sentEvent(locked: Locked, kind: FollowupMail, userId: String, now: Instant): ProductEvent {
        val idle = PausedMeetingFollowup.idleDays(locked.row.pausedAt, now)
        return when (kind) {
            FollowupMail.REMINDER -> ProductEvent(
                ProductEventName.MEETING_PAUSED_REMINDER_SENT,
                userId,
                locked.workspaceId,
                // 늦은 리마인더: 행이 생길 때 이미 기한이 지나 있었다(켜는 날 지난 중지분)
                mapOf("idle_days" to idle, "late" to locked.row.createdAt.isAfter(locked.row.reminderDueAt)),
            )

            FollowupMail.NOTICE -> ProductEvent(
                ProductEventName.MEETING_AUTO_END_NOTICE_SENT,
                userId,
                locked.workspaceId,
                mapOf("idle_days" to idle),
            )
        }
    }
}
