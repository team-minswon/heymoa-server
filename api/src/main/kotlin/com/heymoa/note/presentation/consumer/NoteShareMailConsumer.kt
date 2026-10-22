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
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.SdkException

/**
 * 큐에서 받은 봉투 하나를 수신자별 공유 메일로 바꿉니다. 봉투에는 `mailId` 만 있고 **메일 행과 PDF 는 여기서 다시 읽습니다**
 * (claim-check). 모양은 `NoteResultMailConsumer` 와 같습니다.
 *
 * 대기 중(`PENDING`)이 아닌 수신자는 건너뛰고, **보낸 직후 수신자마다 따로 커밋해 찍습니다** — 트랜잭션 하나로 묶으면 뒤
 * 수신자가 실패해 롤백될 때 이미 나간 수신자의 기록도 사라져 재배달이 같은 사람에게 또 보냅니다. SES 가 받는 사람 탓으로
 * 거절하면 그 수신자는 실패로 끝내고 다시 보내지 않습니다. 그 밖의 실패는 나머지를 다 보낸 뒤 첫 실패를 던집니다 — 던지면
 * 큐가 재배달하고 상한을 넘기면 DLQ 로 갑니다.
 *
 * 수신자 주소와 메시지는 로그에 넣지 않습니다. 수신자는 행 id(`recipientId`)로만 가리킵니다.
 */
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
        // 수명 주기(30일)가 지운 뒤 DLQ 를 다시 흘리면 없습니다. 다시 받아도 안 생기므로 던지지 않고, 남은 수신자를 실패로
        // 끝내 조회가 진행 중에 머물지 않게 합니다
        val pdf = pdfStore.get(mail.objectKey)
        if (pdf == null) {
            log.warn("회의록 공유 메일 발송 건너뜀: mailId={}, count={}, reason=file_not_found", mailId, pending.size)
            pending.forEach { recipientHandler.failPending(checkNotNull(it.id)) }
            return
        }

        val requester = userRepository.findById(mail.requestedBy)
        // 보낸 사람 이름은 그 워크스페이스에서 보이는 이름이다(APP-1204)
        val requesterName = requester?.let {
            memberNames.namesOf(mail.workspaceId, listOf(mail.requestedBy))[mail.requestedBy]
        }
        val attachment = EmailAttachment(mail.attachmentFileName, NoteShareMail.PDF_CONTENT_TYPE, pdf)
        val deliveries = pending.map { recipient ->
            sendTo(
                recipient,
                NoteShareEmail(
                    mailId = mailId,
                    to = recipient.email,
                    replyTo = requester?.email,
                    requesterName = requesterName ?: "",
                    subject = mail.subject,
                    noteTitle = mail.noteTitle,
                    meetingAt = mail.meetingAt,
                    message = mail.message,
                    attachment = attachment,
                ),
            )
        }

        // 봉투 하나에 한 줄입니다. 수신자별 성공 줄은 SesEmailSender 의 `이메일 발송 완료`(referenceId=mailId)가 남깁니다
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

    /** 수신자 한 명에게 보냅니다. 실패는 세고 남긴 뒤 던지지 않고 돌려줍니다 — 나머지 수신자도 보내야 합니다. */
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
                logSendFailure(email.mailId, recipientId, failure)
            } else {
                // 발송 전 잠금 조회나 발송 뒤 sent_at 저장에서 난 DB 오류입니다. 발송 실패로 세지 않습니다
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

    /** SES 거부 메시지에는 수신자 이메일이 들어갈 수 있습니다 — `InvitationEmailConsumer` 와 같이 예외를 통째로 넘기지 않습니다. */
    private fun logSendFailure(mailId: String, recipientId: String, e: Exception) {
        when (e) {
            is EmailRejectedException -> log.warn(
                "회의록 공유 메일 발송 거절: mailId={}, recipientId={}, exception={}, statusCode={}, errorCode={}, awsRequestId={}",
                mailId,
                recipientId,
                e.javaClass.simpleName,
                e.statusCode,
                e.errorCode,
                e.awsRequestId,
            )

            is AwsServiceException -> log.warn(
                "회의록 공유 메일 발송 실패: mailId={}, recipientId={}, exception={}, statusCode={}, errorCode={}, awsRequestId={}",
                mailId,
                recipientId,
                e.javaClass.simpleName,
                e.statusCode(),
                e.awsErrorDetails()?.errorCode(),
                e.requestId(),
            )

            is SdkException -> log.warn(
                "회의록 공유 메일 발송 실패: mailId={}, recipientId={}, exception={}, cause={}",
                mailId,
                recipientId,
                e.javaClass.simpleName,
                e.cause?.javaClass?.simpleName ?: "-",
            )

            else -> log.error("회의록 공유 메일 발송 실패: mailId={}, recipientId={}", mailId, recipientId, e)
        }
    }

    private sealed interface Delivery {
        data object Sent : Delivery

        /** 다른 소비자가 먼저 보냈습니다. */
        data object AlreadySent : Delivery

        /** 수신자 행이 없어 보낼 곳이 없습니다. */
        data object Skipped : Delivery

        /** SES 가 받는 사람 탓으로 거절했습니다. 다시 보내지 않습니다. */
        data object Rejected : Delivery

        data class Failed(val exception: Exception) : Delivery
    }
}
