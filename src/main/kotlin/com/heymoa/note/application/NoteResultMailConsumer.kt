package com.heymoa.note.application

import com.heymoa.common.application.email.MailKind
import com.heymoa.common.application.email.SendEmailHandler
import com.heymoa.common.infra.email.MailMetrics
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.SdkException
import java.time.Clock

/**
 * 큐에서 받은 봉투 하나를 수신자별 메일로 바꾼다. 봉투에는 `mailId` 만 있고 **입력은 전부 여기서 다시 읽는다**(claim-check).
 *
 * `sent_at` 이 있는 수신자는 건너뛰고, **보낸 직후 수신자마다 따로 커밋해 찍는다** -- 트랜잭션 하나로 묶으면 뒤 수신자가
 * 실패해 롤백될 때 이미 나간 수신자의 기록도 사라져 재배달이 같은 사람에게 또 보낸다. 한 명이 실패해도 나머지는 보내고,
 * 끝에서 첫 실패를 던진다 -- 던지면 큐가 재배달하고 상한을 넘기면 DLQ 로 간다.
 */
@Component
class NoteResultMailConsumer(
    private val noteResultMailRepository: NoteResultMailRepository,
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val sendEmailHandler: SendEmailHandler,
    @Value("\${app.web.base-url}") private val webBaseUrl: String,
    private val clock: Clock,
    private val mailMetrics: MailMetrics,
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
        val requester = userRepository.findById(mail.requestedBy)
        val noteUrl = "$webBaseUrl/w/${mail.workspaceId}/notes/${mail.noteId}"

        // DLQ 를 며칠 뒤 다시 흘려도 그 사이 워크스페이스를 떠난 사람에게는 안 보낸다 -- 나간 메일은 회수할 수 없다.
        // sent_at 을 찍지 않으므로 기록상 못 보낸 수신자로 남는다
        val (members, departed) = pending.partition {
            workspaceMemberRepository.findByWorkspaceIdAndUserId(mail.workspaceId, it.userId) != null
        }
        if (departed.isNotEmpty()) {
            log.info("회의 결과 메일 발송 건너뜀: mailId={}, count={}, reason=not_workspace_member", mailId, departed.size)
        }

        var firstFailure: Exception? = null
        members.forEach { recipient ->
            val user = userRepository.findById(recipient.userId)
            if (user == null) {
                log.warn("회의 결과 메일 발송 건너뜀: mailId={}, targetUserId={}, reason=user_not_found", mailId, recipient.userId)
                return@forEach
            }
            try {
                sendEmailHandler.send(
                    NoteResultEmail(
                        mailId = mailId,
                        to = user.email,
                        replyTo = requester?.email,
                        requesterName = requester?.name ?: "",
                        subject = mail.subject,
                        body = mail.body,
                        noteUrl = noteUrl,
                    ),
                )
            } catch (e: Exception) {
                mailMetrics.failed(MailKind.NOTE_RESULT)
                logSendFailure(mailId, e)
                firstFailure = firstFailure ?: e
                return@forEach
            }
            mailMetrics.sent(MailKind.NOTE_RESULT)
            // **보낸 뒤에 찍는다.** 먼저 찍으면 실패한 메일이 보낸 것으로 남아 재배달이 와도 안 나간다
            recipient.markSent(clock.instant())
            noteResultMailRepository.saveRecipients(listOf(recipient))
        }
        firstFailure?.let { throw it }
    }

    /** SES 거부 메시지에는 수신자 이메일이 들어갈 수 있다 -- [InvitationEmailConsumer] 와 같이 예외를 통째로 넘기지 않는다. */
    private fun logSendFailure(mailId: String, e: Exception) {
        when (e) {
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
}
