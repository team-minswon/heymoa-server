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
                    log.warn("초대 이메일 발송 실패: invitationId={}", event.invitationId, e)
                }
            }
        } catch (e: Exception) {
            // executor 큐 포화·종료 중 거부 — 발송만 포기하고 초대는 이미 커밋됐다
            log.warn("초대 이메일 발송 접수 실패: invitationId={}", event.invitationId, e)
        }
    }
}
