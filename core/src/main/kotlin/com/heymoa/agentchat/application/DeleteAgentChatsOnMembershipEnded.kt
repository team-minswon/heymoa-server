package com.heymoa.agentchat.application

import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent.Cause
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

@Component
class DeleteAgentChatsOnMembershipEnded(private val deletion: AgentChatDeletionHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: WorkspaceMembershipEndedEvent) {
        if (event.cause == Cause.WORKSPACE_DELETED) return
        val deleted = deletion.delete(AgentChatDeletionTarget.OwnedIn(event.userId, event.workspaceId))
        if (deleted.isEmpty()) return
        log.info(
            "떠난 멤버 에이전트 챗 삭제 완료: workspaceId={}, targetUserId={}, chatCount={}, reason={}",
            event.workspaceId,
            event.userId,
            deleted.size,
            event.cause.name.lowercase(),
        )
    }
}
