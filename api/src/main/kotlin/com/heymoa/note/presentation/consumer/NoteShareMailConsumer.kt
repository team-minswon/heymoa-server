package com.heymoa.note.presentation.consumer

import com.heymoa.note.application.NoteShareEmail
import com.heymoa.note.application.NoteShareMailPdfStore
import com.heymoa.note.application.NoteShareMailRecipientHandler
import com.heymoa.note.application.NoteShareMailRepository
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailRecipient
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.shared.application.email.EmailAttachment
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class NoteShareMailConsumer(
    private val noteShareMailRepository: NoteShareMailRepository,
    private val pdfStore: NoteShareMailPdfStore,
    private val userRepository: UserRepository,
    private val emailSendPort: EmailSendPort,
    private val recipientHandler: NoteShareMailRecipientHandler,
    private val mailMetrics: MailMetrics,
    private val memberNames: WorkspaceMemberNameHandler,
) : MessageConsumer {
    private val log = LoggerFactory.getLogger(javaClass)

    override val destination = Destination.OUTBOUND

    override val eventType = NoteOutboxEvent.NOTE_SHARE_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) {
        val mailId = message.aggregateId
        val mail = noteShareMailRepository.findById(mailId)
        if (mail == null) {
            log.warn("회의록 공유 메일 발송 건너뜀: mailId={}, reason=mail_not_found", mailId)
            return
        }
        val pending = noteShareMailRepository.findRecipients(mailId).filter { it.isPending }
        if (pending.isEmpty()) {
            log.info("회의록 공유 메일 발송 건너뜀: mailId={}, eventId={}, reason=already_sent", mailId, message.eventId)
            return
        }
        val pdf = pdfStore.get(mail.objectKey)
        if (pdf == null) {
            log.warn("회의록 공유 메일 발송 건너뜀: mailId={}, count={}, reason=file_not_found", mailId, pending.size)
            pending.forEach { recipientHandler.failPending(checkNotNull(it.id)) }
            return
        }

        val requester = userRepository.findById(mail.requestedBy)?.takeUnless { it.isDeleted }
        val requesterName = requester?.let {
            memberNames.namesOf(mail.workspaceId, listOf(mail.requestedBy))[mail.requestedBy]
        }
        val deliveries = pending.map { recipient ->
            val language = mailLanguage(userRepository.findByEmail(recipient.email)?.language, requester?.language)
            val attachment = EmailAttachment(mail.attachmentFileName(language), NoteShareMail.PDF_CONTENT_TYPE, pdf)
            sendTo(
                recipient,
                NoteShareEmail(
                    mailId = mailId,
                    to = recipient.email,
                    replyTo = requester?.email,
                    requesterName = requesterName ?: "",
                    subject = mail.subject(language),
                    noteTitle = mail.noteTitle,
                    meetingAt = mail.meetingAt,
                    message = mail.message,
                    attachment = attachment,
                    recipientId = recipient.id,
                    language = language,
                ),
            )
        }

        val sent = deliveries.count { it == Delivery.Sent }
        if (sent > 0) {
            log.info(
                "회의록 공유 메일 발송 완료: mailId={}, noteId={}, count={}, failedCount={}",
                mailId,
                mail.noteId,
                sent,
                deliveries.count { it is Delivery.Failed || it == Delivery.Rejected },
            )
        }
        val alreadySent = deliveries.count { it == Delivery.AlreadySent }
        if (alreadySent > 0) {
            log.info("회의록 공유 메일 발송 건너뜀: mailId={}, count={}, reason=already_sent", mailId, alreadySent)
        }
        deliveries.filterIsInstance<Delivery.Failed>().firstOrNull()?.let { throw it.exception }
    }

    private fun sendTo(recipient: NoteShareMailRecipient, email: NoteShareEmail): Delivery {
        val recipientId = checkNotNull(recipient.id)
        var sendError: Exception? = null
        val result = try {
            recipientHandler.sendOnce(recipientId) {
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
                mailMetrics.failed(MailKind.NOTE_SHARE)
            } else {
                log.error(
                    "회의록 공유 메일 기록 실패: mailId={}, recipientId={}, reason=persist_failed",
                    email.mailId,
                    recipientId,
                    e,
                )
            }
            return Delivery.Failed(e)
        }
        return when (result) {
            NoteShareMailRecipientHandler.Result.Sent -> {
                mailMetrics.sent(MailKind.NOTE_SHARE)
                Delivery.Sent
            }

            is NoteShareMailRecipientHandler.Result.Rejected -> {
                mailMetrics.failed(MailKind.NOTE_SHARE)
                log.warn(
                    "회의록 공유 메일 발송 거절: mailId={}, recipientId={}, reason={}",
                    email.mailId,
                    recipientId,
                    result.reason,
                )
                Delivery.Rejected
            }

            NoteShareMailRecipientHandler.Result.AlreadyHandled -> Delivery.AlreadySent

            NoteShareMailRecipientHandler.Result.NotFound -> {
                log.warn(
                    "회의록 공유 메일 발송 건너뜀: mailId={}, recipientId={}, reason=recipient_not_found",
                    email.mailId,
                    recipientId,
                )
                Delivery.Skipped
            }
        }
    }

    private sealed interface Delivery {
        data object Sent : Delivery

        data object AlreadySent : Delivery

        data object Skipped : Delivery

        data object Rejected : Delivery

        data class Failed(val exception: Exception) : Delivery
    }
}
