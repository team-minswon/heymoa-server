package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationCreatedEvent
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 초대 저장 트랜잭션이 커밋된 뒤에만 발송한다 — 발송 실패가 초대를 되돌리지 않고,
 * 롤백된 초대의 메일이 나가지도 않는다.
 */
@Component
class InvitationEmailListener(
    private val sendInvitationEmailHandler: SendInvitationEmailHandler,
    @Value("\${app.web.base-url}") private val webBaseUrl: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: WorkspaceInvitationCreatedEvent) {
        try {
            sendInvitationEmailHandler.send(
                InvitationEmail(
                    invitationId = event.invitationId,
                    to = event.inviteeEmail,
                    workspaceName = event.workspaceName,
                    inviterName = event.inviterName,
                    acceptUrl = "$webBaseUrl/invite?token=${event.token}",
                    expiresAt = event.expiresAt,
                ),
            )
        } catch (e: Exception) {
            // ponytail: 재시도 없음 — 가입자는 인앱 알림이 남고, 미가입자는 만료 후 재초대가 복구 경로
            log.warn("초대 이메일 발송 실패: invitationId={}", event.invitationId, e)
        }
    }
}
