package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class RevokeAgentDelegationsOnMembershipEnded(
    private val repository: AgentDelegationRepository,
    private val revocation: AgentDelegationRevocationHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: WorkspaceMembershipEndedEvent) {
        val unrevoked = repository.findUnrevokedByWorkspaceIdAndUserIdForUpdate(event.workspaceId, event.userId)
        revocation.revoke(unrevoked, AgentDelegationRevokeReason.MEMBERSHIP_ENDED, clock.instant())
        unrevoked.forEach { delegation ->
            log.info(
                "떠난 멤버 외부 에이전트 위임 회수 완료: workspaceId={}, targetUserId={}, delegationId={}, reason={}",
                event.workspaceId,
                event.userId,
                delegation.id,
                event.cause.name.lowercase(),
            )
        }
    }
}
