package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 워크스페이스를 떠난 사람이 그 워크스페이스에 맡긴 위임을 거둔다(APP-801).
 *
 * **동기 리스너다** — 멤버 행을 지운 트랜잭션과 워크스페이스 락 안에서 돈다. 위임 만들기도 같은 락을 잡으므로
 * 떠나는 사이에 새 위임이 끼어들지 못한다([CreateAgentDelegationService]).
 */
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
