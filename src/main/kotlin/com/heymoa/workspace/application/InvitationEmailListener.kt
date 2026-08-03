package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationCreatedEvent
import com.heymoa.workspace.infra.email.InvitationEmailExecutorConfig.Companion.INVITATION_EMAIL_EXECUTOR
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.task.TaskExecutor
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.SdkException

/**
 * 초대 저장 트랜잭션이 커밋된 뒤에만 발송한다 — 발송 실패가 초대를 되돌리지 않고,
 * 롤백된 초대의 메일이 나가지도 않는다. 실제 발송은 전용 executor로 넘긴다 —
 * AFTER_COMMIT 콜백 안에서 동기 호출하면 발송 왕복 내내 DB 커넥션이 풀로 돌아가지 못한다.
 */
@Component
class InvitationEmailListener(
    private val sendInvitationEmailHandler: SendInvitationEmailHandler,
    @Qualifier(INVITATION_EMAIL_EXECUTOR) private val emailExecutor: TaskExecutor,
    @Value("\${app.web.base-url}") private val webBaseUrl: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private fun logSendFailure(invitationId: String, e: Exception) {
        when (e) {
            // SES 거부 메시지에는 수신자 이메일이 들어갈 수 있다(미인증 identity 목록 등) —
            // 예상된 실패라 스택도 원문도 없이 구조화 필드만 남긴다
            is AwsServiceException -> log.warn(
                "초대 이메일 발송 실패: invitationId={}, exception={}, statusCode={}, errorCode={}, awsRequestId={}",
                invitationId,
                e.javaClass.simpleName,
                e.statusCode(),
                e.awsErrorDetails()?.errorCode(),
                e.requestId(),
            )

            // 타임아웃·자격 증명 같은 클라이언트 예외도 예상된 외부 호출 실패다 —
            // 스택 없이 원인 클래스만 남긴다 (초대마다 스택이 쌓이면 부피가 수십 배가 된다)
            is SdkException -> log.warn(
                "초대 이메일 발송 실패: invitationId={}, exception={}, cause={}",
                invitationId,
                e.javaClass.simpleName,
                e.cause?.javaClass?.simpleName ?: "-",
            )

            // 예상 못 한 실패는 스택을 남긴다 (로깅 규칙)
            else -> log.warn("초대 이메일 발송 실패: invitationId={}", invitationId, e)
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: WorkspaceInvitationCreatedEvent) {
        val email = InvitationEmail(
            invitationId = event.invitationId,
            to = event.inviteeEmail,
            workspaceName = event.workspaceName,
            inviterName = event.inviterName,
            acceptUrl = "$webBaseUrl/invite?token=${event.token}",
            expiresAt = event.expiresAt,
        )
        try {
            emailExecutor.execute {
                try {
                    sendInvitationEmailHandler.send(email)
                } catch (e: Exception) {
                    // ponytail: 재시도 없음 — 가입자는 인앱 알림이 남고, 재초대가 복구 경로
                    logSendFailure(event.invitationId, e)
                }
            }
        } catch (e: Exception) {
            // executor 큐 포화·종료 중 거부 — 발송만 포기하고 초대는 이미 커밋됐다
            log.warn("초대 이메일 발송 접수 실패: invitationId={}", event.invitationId, e)
        }
    }
}
