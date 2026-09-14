package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.SdkException
import java.time.Clock

/**
 * 아웃박스 행 하나를 초대 메일 한 통으로 바꾼다.
 *
 * 행에 실린 것은 `invitationId` 하나뿐이고 **입력은 전부 여기서 다시 읽는다**(claim-check).
 * 그래서 재시도할 때 낡은 워크스페이스 이름이 나가지 않고, 실패한 메시지가 DLQ 나 로그에
 * 수신자 주소를 남기지도 않는다.
 */
@Component
class InvitationEmailDispatcher(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val userRepository: UserRepository,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val sendInvitationEmailHandler: SendInvitationEmailHandler,
    @Value("\${app.web.base-url}") private val webBaseUrl: String,
    private val clock: Clock,
) : OutboxDispatcher {
    private val log = LoggerFactory.getLogger(javaClass)

    override val eventType = WorkspaceOutboxEvent.MEMBER_INVITED.name

    override fun dispatch(event: OutboxEvent) {
        val invitationId = event.aggregateId
        // **행을 잠그고 읽는다.** 아웃박스 행의 SKIP LOCKED 는 초대 행을 안 지킨다 -- 읽은 뒤
        // 취소가 커밋되면 토큰 갱신의 UPDATE 가 모든 열을 쓰면서(@DynamicUpdate 가 없다)
        // 읽어둔 PENDING 까지 되살려, 취소한 초대의 링크가 살아난다
        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
        if (invitation == null) {
            log.warn("초대가 없어 메일을 건너뛴다: invitationId={}", invitationId)
            return
        }
        // 발행이 밀린 사이 취소·수락됐을 수 있다. 죽은 초대의 링크를 보내지 않는다
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            log.info("PENDING 이 아니라 메일을 건너뛴다: invitationId={}, status={}", invitationId, invitation.status)
            return
        }
        // **PENDING 만으로는 부족하다.** 초대는 시간이 지났다고 스스로 EXPIRED 가 되지 않고
        // 누가 건드릴 때만 전이한다. 안 보면 이미 죽은 링크를 메일로 보낸다
        if (invitation.isExpired(clock.instant())) {
            log.info("만료돼 메일을 건너뛴다: invitationId={}", invitationId)
            return
        }

        val workspace = requireNotNull(workspaceRepository.findById(invitation.workspaceId)) { "워크스페이스가 없습니다." }
        val inviter = requireNotNull(userRepository.findById(invitation.inviterUserId)) { "초대자 정보가 없습니다." }

        // **실패하면 되돌린다.** 아웃박스는 실패해도 롤백하지 않으므로(retry_count 가 같이
        // 날아간다) 바꾼 digest 가 그대로 커밋된다. SES 가 첫 메일을 접수하고 응답만 늦어
        // 예외가 났다면 그 메일은 이미 도착해 있는데, 다음 시도가 또 재발급했다가 발송에
        // 실패하면 **도착한 링크까지 죽는다** -- 상한을 다 쓰면 받은 메일 전부가 무효다.
        val deliveredDigest = invitation.tokenDigest
        val issued = invitationTokenCodec.issue()
        invitation.reissueToken(issued.digest)

        try {
            sendInvitationEmailHandler.send(
                InvitationEmail(
                    invitationId = invitationId,
                    to = invitation.inviteeEmail,
                    workspaceName = workspace.name,
                    inviterName = inviter.name,
                    acceptUrl = "$webBaseUrl/invite?token=${issued.token}",
                    expiresAt = invitation.expiresAt,
                ),
            )
        } catch (e: Exception) {
            invitation.reissueToken(deliveredDigest)
            logSendFailure(invitationId, e)
            throw e
        }
    }

    /**
     * AWS 가 4xx 로 거절한 것은 **같은 입력으로 다시 보내도 같은 답입니다** -- 미인증 identity,
     * suppression list, 정지된 계정, 잘못된 주소. 여섯 시간을 태워도 안 나가고, 그 사이 뒤에
     * 밀린 멀쩡한 메일이 같은 poller 를 기다립니다.
     *
     * 스로틀만 4xx 안에서 예외입니다 -- `TooManyRequests` 는 기다리면 풀립니다. 5xx 와 SDK
     * 클라이언트 예외(타임아웃·연결)는 전부 재시도합니다.
     */
    override fun isRetryable(e: Exception): Boolean = when {
        e !is AwsServiceException -> true
        e.isThrottlingException() -> true
        else -> e.statusCode() !in 400..499
    }

    /**
     * **SES 거부 메시지에는 수신자 이메일이 들어갈 수 있습니다**(미인증 identity 목록 등).
     * 예상된 실패라 스택도 원문도 없이 구조화 필드만 남깁니다. 재시도와 격리는 아웃박스가
     * 맡으므로 여기서는 남기기만 하고 다시 던집니다.
     */
    private fun logSendFailure(invitationId: String, e: Exception) {
        when (e) {
            is AwsServiceException -> log.warn(
                "초대 이메일 발송 실패: invitationId={}, exception={}, statusCode={}, errorCode={}, awsRequestId={}",
                invitationId,
                e.javaClass.simpleName,
                e.statusCode(),
                e.awsErrorDetails()?.errorCode(),
                e.requestId(),
            )

            // 타임아웃·자격 증명 같은 클라이언트 예외도 예상된 외부 호출 실패입니다 --
            // 스택 없이 원인 클래스만 남깁니다
            is SdkException -> log.warn(
                "초대 이메일 발송 실패: invitationId={}, exception={}, cause={}",
                invitationId,
                e.javaClass.simpleName,
                e.cause?.javaClass?.simpleName ?: "-",
            )

            // 예상 못 한 실패는 스택을 남깁니다 (로깅 규칙)
            else -> log.warn("초대 이메일 발송 실패: invitationId={}", invitationId, e)
        }
    }
}
