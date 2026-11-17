package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class RevokeWorkspaceAgentDelegationService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val repository: AgentDelegationRepository,
    private val revocation: AgentDelegationRevocationHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, delegationId: String) {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        val delegation = repository.findByIdForUpdate(delegationId)
            ?.takeIf { it.workspaceId == workspaceId }
            ?: throw AgentDelegationNotFoundException()
        val now = clock.instant()
        if (!delegation.isActive(now)) return
        revocation.revoke(listOf(delegation), AgentDelegationRevokeReason.ADMIN, now)
        log.info(
            "관리자 외부 에이전트 위임 회수 완료: userId={}, targetUserId={}, workspaceId={}, delegationId={}, reason=admin",
            userId,
            delegation.userId,
            workspaceId,
            delegationId,
        )
    }
}
