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

data class SendPausedMeetingMailCommand(
    val kind: FollowupMail,
    val followupId: String,
    val noteId: String,
    val queuedAt: Instant,
    val eventId: Long? = null,
)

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
            mailMetrics.failed(email.kind)
            throw e
        }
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
            metrics.mailRejected(mailKind.name, MeetingFollowupMetrics.REJECT_REQUEST_OR_CONTENT)
            throw e
        }
        metrics.mailRejected(mailKind.name, MeetingFollowupMetrics.REJECT_RECIPIENT_INVALID)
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
