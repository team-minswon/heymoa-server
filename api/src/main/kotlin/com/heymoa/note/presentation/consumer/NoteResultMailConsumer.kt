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
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.SdkException

/**
 * 큐에서 받은 봉투 하나를 수신자별 메일로 바꿉니다. 봉투에는 `mailId` 만 있고 **입력은 전부 여기서 다시 읽습니다**(claim-check).
 *
 * `sent_at` 이 있는 수신자는 건너뛰고, **보낸 직후 수신자마다 따로 커밋해 찍습니다** — 트랜잭션 하나로 묶으면 뒤 수신자가
 * 실패해 롤백될 때 이미 나간 수신자의 기록도 사라져 재배달이 같은 사람에게 또 보냅니다. 한 명이 실패해도 나머지는 보내고,
 * 끝에서 첫 실패를 던집니다 — 던지면 큐가 재배달하고 상한을 넘기면 DLQ 로 갑니다.
 *
 * 보내기와 찍기는 [NoteResultMailRecipientHandler] 가 수신자 행을 잠근 채 합니다. 중복 배달로 두 소비자가 함께 돌아도 한
 * 수신자에게는 한쪽만 보냅니다.
 */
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

        // DLQ 를 며칠 뒤 다시 흘려도 그 사이 워크스페이스를 떠난 사람에게는 안 보냅니다 — 나간 메일은 회수할 수 없습니다.
        // sent_at 을 찍지 않으므로 기록상 못 보낸 수신자로 남습니다
        val memberIds = workspaceMemberRepository.findMemberUserIds(mail.workspaceId, pending.map { it.userId })
        val (members, departed) = pending.partition { it.userId in memberIds }
        if (departed.isNotEmpty()) {
            log.info("회의 결과 메일 발송 건너뜀: mailId={}, count={}, reason=not_workspace_member", mailId, departed.size)
        }

        val requester = userRepository.findById(mail.requestedBy)
        val users = userRepository.findAllByIdIn(members.map { it.userId }).associateBy { it.id }
        val noteUrl = WebLinks.note(web.baseUrl, mail.workspaceId, mail.noteId)
        // 요청한 사람 이름은 그 워크스페이스에서 보이는 이름이다(APP-1204)
        val requesterName = memberNames.namesOf(mail.workspaceId, listOf(mail.requestedBy))[mail.requestedBy]
        val deliveries = members.map { sendTo(it, users[it.userId], mail, requester, requesterName, noteUrl) }

        // 봉투 하나에 한 줄입니다. 수신자별 성공 줄은 SesEmailSender 의 `이메일 발송 완료`(referenceId=mailId)가 남깁니다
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

    /** 수신자 한 명에게 보냅니다. 실패는 세고 남긴 뒤 던지지 않고 돌려줍니다 — 나머지 수신자도 보내야 합니다. */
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
                logSendFailure(mailId, failure)
            } else {
                // 발송 전 잠금 조회나 발송 뒤 sent_at 저장에서 난 DB 오류입니다. 발송 실패로 세지 않습니다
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

    /** SES 거부 메시지에는 수신자 이메일이 들어갈 수 있습니다 — `InvitationEmailConsumer` 와 같이 예외를 통째로 넘기지 않습니다. */
    private fun logSendFailure(mailId: String, e: Exception) {
        when (e) {
            is EmailRejectedException -> log.warn(
                "회의 결과 메일 발송 거절: mailId={}, exception={}, statusCode={}, errorCode={}, awsRequestId={}",
                mailId,
                e.javaClass.simpleName,
                e.statusCode,
                e.errorCode,
                e.awsRequestId,
            )

            is AwsServiceException -> log.warn(
                "회의 결과 메일 발송 실패: mailId={}, exception={}, statusCode={}, errorCode={}, awsRequestId={}",
                mailId,
                e.javaClass.simpleName,
                e.statusCode(),
                e.awsErrorDetails()?.errorCode(),
                e.requestId(),
            )

            is SdkException -> log.warn(
                "회의 결과 메일 발송 실패: mailId={}, exception={}, cause={}",
                mailId,
                e.javaClass.simpleName,
                e.cause?.javaClass?.simpleName ?: "-",
            )

            else -> log.error("회의 결과 메일 발송 실패: mailId={}", mailId, e)
        }
    }

    private sealed interface Delivery {
        data object Sent : Delivery

        /** 다른 소비자가 먼저 보냈습니다. */
        data object AlreadySent : Delivery

        /** 계정이나 수신자 행이 없어 보낼 곳이 없습니다. */
        data object Skipped : Delivery

        data class Failed(val exception: Exception) : Delivery
    }
}
