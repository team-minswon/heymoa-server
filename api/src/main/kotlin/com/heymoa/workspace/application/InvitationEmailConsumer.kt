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
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.SdkException
import java.time.Clock

/**
 * 큐에서 받은 봉투 하나를 초대 메일 한 통으로 바꾼다.
 *
 * 봉투에는 `invitationId` 만 있고 **입력은 전부 여기서 다시 읽는다**(claim-check). 재배달할 때
 * 낡은 이름이 나가지 않고, 실패한 메시지가 DLQ 에 수신자 주소를 남기지도 않는다.
 *
 * 여기서 재시도하지 않는다 -- 던지면 큐가 재배달하고 상한을 넘기면 DLQ 로 간다.
 */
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
) : MessageConsumer {
    private val log = LoggerFactory.getLogger(javaClass)

    override val destination = Destination.OUTBOUND

    override val eventType = WorkspaceOutboxEvent.MEMBER_INVITED.name

    @Transactional
    override fun consume(message: OutboxMessage) {
        val invitationId = message.aggregateId
        // 읽은 뒤 취소가 커밋되면, 토큰 갱신 UPDATE 가 모든 열을 쓰면서(@DynamicUpdate 가 없다)
        // 읽어둔 PENDING 까지 되살려 취소한 초대의 링크가 산다
        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
        if (invitation == null) {
            log.warn("초대 이메일 발송 건너뜀: invitationId={}, reason=invitation_not_found", invitationId)
            return
        }
        // 또 보내면 토큰을 다시 발급해서 **먼저 간 메일의 링크가 죽는다** -- 사용자는 두 통을
        // 받고 첫 통이 안 열린다. Standard 큐에서 중복 수신은 정상이다
        if (invitation.emailSentAt != null) {
            log.info("초대 이메일 발송 건너뜀: invitationId={}, eventId={}, reason=already_sent", invitationId, message.eventId)
            return
        }
        // 발행이 밀린 사이 취소·수락됐을 수 있다. 죽은 초대의 링크를 보내지 않는다
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            log.info("초대 이메일 발송 건너뜀: invitationId={}, status={}, reason=not_pending", invitationId, invitation.status)
            return
        }
        // 초대는 시간이 지났다고 스스로 EXPIRED 가 되지 않고 누가 건드릴 때만 전이한다.
        // PENDING 만 보면 이미 죽은 링크를 보낸다
        val now = clock.instant()
        if (invitation.isExpired(now)) {
            log.info("초대 이메일 발송 건너뜀: invitationId={}, reason=expired", invitationId)
            return
        }

        val workspace = requireNotNull(workspaceRepository.findById(invitation.workspaceId)) { "워크스페이스가 없습니다." }
        // 초대한 사람은 그 워크스페이스에서 보이는 이름이다(APP-1204)
        val inviterName =
            requireNotNull(
                memberNames.namesOf(invitation.workspaceId, listOf(invitation.inviterUserId))[invitation.inviterUserId],
            ) {
                "초대자 정보가 없습니다."
            }

        val issued = invitationTokenCodec.issue()
        invitation.reissueToken(issued.digest)

        try {
            emailSendPort.send(
                InvitationEmail(
                    invitationId = invitationId,
                    to = invitation.inviteeEmail,
                    workspaceName = workspace.name,
                    inviterName = inviterName,
                    acceptUrl = WebLinks.invite(web.baseUrl, issued.token),
                    expiresAt = invitation.expiresAt,
                ),
            )
        } catch (e: Exception) {
            // 던지면 트랜잭션이 롤백돼 재발급한 digest 도 같이 돌아간다 -- 이미 도착한 링크가 산다
            mailMetrics.failed(MailKind.INVITATION)
            logSendFailure(invitationId, e)
            throw e
        }

        mailMetrics.sent(MailKind.INVITATION)
        // **보낸 뒤에 찍는다.** 먼저 찍으면 실패한 메일이 보낸 것으로 남아 재배달이 와도 안 나간다
        invitation.markEmailSent(now)
        // 토큰 재발급과 발송 표시 두 변경을 보낸 뒤 한 번에 저장한다. 발송이 던지면 저장 없이 롤백된다
        workspaceInvitationRepository.save(invitation)
        // 「초대 합류율」의 분모(정상 전달된 초대)다. web 의 `invite_sent` 는 누른 순간이라 발송 실패도 센다(APP-1071)
        productEvents.record(
            ProductEvent(ProductEventName.INVITATION_EMAIL_SENT, invitation.inviterUserId, invitation.workspaceId),
        )
        log.info("초대 이메일 발송 완료: invitationId={}, workspaceId={}", invitationId, invitation.workspaceId)
    }

    /**
     * **SES 거부 메시지에는 수신자 이메일이 들어갈 수 있습니다**(미인증 identity 목록 등).
     * 그래서 예외를 통째로 넘기지 않고 구조화 필드만 남깁니다.
     */
    private fun logSendFailure(invitationId: String, e: Exception) {
        when (e) {
            is EmailRejectedException -> log.warn(
                "초대 이메일 발송 거절: invitationId={}, exception={}, statusCode={}, errorCode={}, awsRequestId={}",
                invitationId,
                e.javaClass.simpleName,
                e.statusCode,
                e.errorCode,
                e.awsRequestId,
            )

            is AwsServiceException -> log.warn(
                "초대 이메일 발송 실패: invitationId={}, exception={}, statusCode={}, errorCode={}, awsRequestId={}",
                invitationId,
                e.javaClass.simpleName,
                e.statusCode(),
                e.awsErrorDetails()?.errorCode(),
                e.requestId(),
            )

            is SdkException -> log.warn(
                "초대 이메일 발송 실패: invitationId={}, exception={}, cause={}",
                invitationId,
                e.javaClass.simpleName,
                e.cause?.javaClass?.simpleName ?: "-",
            )

            else -> log.error("초대 이메일 발송 실패: invitationId={}", invitationId, e)
        }
    }
}
