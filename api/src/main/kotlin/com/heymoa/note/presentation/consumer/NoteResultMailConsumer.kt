package com.heymoa.note.presentation.consumer

import com.heymoa.note.application.NoteResultEmail
import com.heymoa.note.application.NoteResultMailRecipientHandler
import com.heymoa.note.application.NoteResultMailRecipientHandler.SendResult
import com.heymoa.note.application.NoteResultMailRepository
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.domain.NoteResultMail
import com.heymoa.note.domain.NoteResultMailRecipient
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class NoteResultMailConsumer(
    private val noteResultMailRepository: NoteResultMailRepository,
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val emailSendPort: EmailSendPort,
    private val recipientHandler: NoteResultMailRecipientHandler,
    private val web: WebProperties,
    private val mailMetrics: MailMetrics,
    private val memberNames: WorkspaceMemberNameHandler,
) : MessageConsumer {
    private val log = LoggerFactory.getLogger(javaClass)

    override val destination = Destination.OUTBOUND

    override val eventType = NoteOutboxEvent.NOTE_RESULT_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) {
        val mailId = message.aggregateId
        val mail = noteResultMailRepository.findById(mailId)
        if (mail == null) {
            log.warn("회의 결과 메일 발송 건너뜀: mailId={}, reason=mail_not_found", mailId)
            return
        }
        val pending = noteResultMailRepository.findRecipients(mailId).filter { it.sentAt == null }
        if (pending.isEmpty()) {
            log.info("회의 결과 메일 발송 건너뜀: mailId={}, eventId={}, reason=already_sent", mailId, message.eventId)
            return
        }

        val memberIds = workspaceMemberRepository.findMemberUserIds(mail.workspaceId, pending.map { it.userId })
        val (members, departed) = pending.partition { it.userId in memberIds }
        if (departed.isNotEmpty()) {
            log.info("회의 결과 메일 발송 건너뜀: mailId={}, count={}, reason=not_workspace_member", mailId, departed.size)
        }

        val requester = userRepository.findById(mail.requestedBy)?.takeUnless { it.isDeleted }
        val users = userRepository.findAllByIdIn(members.map { it.userId }).associateBy { it.id }
        val noteUrl = WebLinks.note(web.baseUrl, mail.workspaceId, mail.noteId)
        val requesterName = memberNames.namesOf(mail.workspaceId, listOf(mail.requestedBy))[mail.requestedBy]
        val deliveries = members.map { sendTo(it, users[it.userId], mail, requester, requesterName, noteUrl) }

        val sent = deliveries.count { it == Delivery.Sent }
        if (sent > 0) {
            log.info(
                "회의 결과 메일 발송 완료: mailId={}, noteId={}, count={}, failedCount={}",
                mailId,
                mail.noteId,
                sent,
                deliveries.count { it is Delivery.Failed },
            )
        }
        val alreadySent = deliveries.count { it == Delivery.AlreadySent }
        if (alreadySent > 0) {
            log.info("회의 결과 메일 발송 건너뜀: mailId={}, count={}, reason=already_sent", mailId, alreadySent)
        }
        deliveries.filterIsInstance<Delivery.Failed>().firstOrNull()?.let { throw it.exception }
    }

    private fun sendTo(
        recipient: NoteResultMailRecipient,
        user: User?,
        mail: NoteResultMail,
        requester: User?,
        requesterName: String?,
        noteUrl: String,
    ): Delivery {
        val mailId = checkNotNull(mail.id)
        if (user == null) {
            log.warn("회의 결과 메일 발송 건너뜀: mailId={}, targetUserId={}, reason=user_not_found", mailId, recipient.userId)
            return Delivery.Skipped
        }
        val email = NoteResultEmail(
            mailId = mailId,
            to = user.email,
            replyTo = requester?.email,
            requesterName = requesterName ?: "",
            subject = mail.subject,
            body = mail.body,
            noteUrl = noteUrl,
            recipientId = recipient.id,
            language = mailLanguage(user.language, requester?.language),
        )
        var sendError: Exception? = null
        val result = try {
            recipientHandler.sendOnce(checkNotNull(recipient.id)) {
                try {
                    emailSendPort.send(email)
                } catch (e: Exception) {
                    sendError = e
                    throw e
                }
            }
        } catch (e: Exception) {
            val failure = sendError
            if (failure != null) {
                mailMetrics.failed(MailKind.NOTE_RESULT)
                if (failure is EmailRejectedException && failure.byRecipient) {
                    log.info(
                        "회의 결과 메일 발송 건너뜀: mailId={}, targetUserId={}, reason=recipient_invalid",
                        mailId,
                        recipient.userId,
                    )
                    return Delivery.Skipped
                }
            } else {
                log.error("회의 결과 메일 기록 실패: mailId={}, reason=persist_failed", mailId, e)
            }
            return Delivery.Failed(e)
        }
        return when (result) {
            SendResult.SENT -> {
                mailMetrics.sent(MailKind.NOTE_RESULT)
                Delivery.Sent
            }

            SendResult.ALREADY_SENT -> Delivery.AlreadySent

            SendResult.NOT_FOUND -> {
                log.warn(
                    "회의 결과 메일 발송 건너뜀: mailId={}, targetUserId={}, reason=recipient_not_found",
                    mailId,
                    recipient.userId,
                )
                Delivery.Skipped
            }
        }
    }

    private sealed interface Delivery {
        data object Sent : Delivery

        data object AlreadySent : Delivery

        data object Skipped : Delivery

        data class Failed(val exception: Exception) : Delivery
    }
}
