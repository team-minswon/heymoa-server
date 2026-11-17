package com.heymoa.workspace.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class InvitationEmailConsumer(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val emailSendPort: EmailSendPort,
    private val web: WebProperties,
    private val clock: Clock,
    private val memberNames: WorkspaceMemberNameHandler,
    private val mailMetrics: MailMetrics,
    private val productEvents: ProductEvents,
    private val userRepository: UserRepository,
) : MessageConsumer {
    private val log = LoggerFactory.getLogger(javaClass)

    override val destination = Destination.OUTBOUND

    override val eventType = WorkspaceOutboxEvent.MEMBER_INVITED.name

    @Transactional
    override fun consume(message: OutboxMessage) {
        val invitationId = message.aggregateId
        // 토큰 갱신 UPDATE 가 모든 열을 써서(@DynamicUpdate 없음) 읽은 뒤 커밋된 취소를 PENDING 으로 되살립니다
        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
        if (invitation == null) {
            log.warn("초대 이메일 발송 건너뜀: invitationId={}, reason=invitation_not_found", invitationId)
            return
        }
        // Standard 큐는 중복 수신이 정상입니다. 또 보내면 토큰을 다시 발급해 먼저 간 메일의 링크가 죽습니다
        if (invitation.emailSentAt != null) {
            log.info("초대 이메일 발송 건너뜀: invitationId={}, eventId={}, reason=already_sent", invitationId, message.eventId)
            return
        }
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            log.info("초대 이메일 발송 건너뜀: invitationId={}, status={}, reason=not_pending", invitationId, invitation.status)
            return
        }
        val now = clock.instant()
        if (invitation.isExpired(now)) {
            log.info("초대 이메일 발송 건너뜀: invitationId={}, reason=expired", invitationId)
            return
        }

        val workspace = requireNotNull(workspaceRepository.findById(invitation.workspaceId)) { "워크스페이스가 없습니다." }
        val inviterName =
            requireNotNull(
                memberNames.namesOf(invitation.workspaceId, listOf(invitation.inviterUserId))[invitation.inviterUserId],
            ) {
                "초대자 정보가 없습니다."
            }

        val issued = invitationTokenCodec.issue()
        invitation.reissueToken(issued.digest)

        val language = mailLanguage(
            userRepository.findByEmail(invitation.inviteeEmail)?.language,
            userRepository.findById(invitation.inviterUserId)?.language,
        )

        try {
            emailSendPort.send(
                InvitationEmail(
                    invitationId = invitationId,
                    to = invitation.inviteeEmail,
                    workspaceName = workspace.name,
                    inviterName = inviterName,
                    acceptUrl = WebLinks.invite(web.baseUrl, issued.token),
                    expiresAt = invitation.expiresAt,
                    language = language,
                ),
            )
        } catch (e: EmailRejectedException) {
            mailMetrics.failed(MailKind.INVITATION)
            if (!e.byRecipient) throw e
            log.info("초대 이메일 발송 건너뜀: invitationId={}, reason=recipient_invalid", invitationId)
            return
        } catch (e: Exception) {
            mailMetrics.failed(MailKind.INVITATION)
            throw e
        }

        mailMetrics.sent(MailKind.INVITATION)
        invitation.markEmailSent(now)
        workspaceInvitationRepository.save(invitation)
        productEvents.record(
            ProductEvent(ProductEventName.INVITATION_EMAIL_SENT, invitation.inviterUserId, invitation.workspaceId),
        )
        log.info("초대 이메일 발송 완료: invitationId={}, workspaceId={}", invitationId, invitation.workspaceId)
    }
}
