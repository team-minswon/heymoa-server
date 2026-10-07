package com.heymoa.notification.application

import com.heymoa.shared.application.event.WorkspaceInvitationCreatedEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

/**
 * 초대를 받은 가입자에게 알림을 남긴다.
 *
 * **동기 리스너다** — 초대를 저장한 트랜잭션 안에서 돈다. 여기서 던지면 초대 생성도 롤백된다(직접 호출하던 때와
 * 같은 의미). 커밋 뒤나 비동기로 바꾸지 않는다.
 */
@Component
class AppendWorkspaceInvitationNotificationOnInvitationCreated(private val handler: AppendNotificationHandler) {
    @EventListener
    fun on(event: WorkspaceInvitationCreatedEvent) {
        handler.appendWorkspaceInvitation(event.inviteeUserId, event.invitationId)
    }
}
