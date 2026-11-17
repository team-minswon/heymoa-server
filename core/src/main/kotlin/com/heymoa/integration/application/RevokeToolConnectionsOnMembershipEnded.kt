package com.heymoa.integration.application

import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

@Component
class RevokeToolConnectionsOnMembershipEnded(private val repository: ToolConnectionRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: WorkspaceMembershipEndedEvent) {
        repository.deleteByWorkspaceIdAndConnectedByUserId(event.workspaceId, event.userId).forEach { provider ->
            log.info(
                "떠난 멤버 도구 연동 해제 완료: workspaceId={}, provider={}, targetUserId={}, reason={}",
                event.workspaceId,
                provider,
                event.userId,
                event.cause.name.lowercase(),
            )
        }
    }
}
