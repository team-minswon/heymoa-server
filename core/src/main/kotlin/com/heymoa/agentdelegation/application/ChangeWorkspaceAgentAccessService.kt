package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import com.heymoa.workspace.application.WorkspaceRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ChangeWorkspaceAgentAccessService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceRepository: WorkspaceRepository,
    private val delegationRepository: AgentDelegationRepository,
    private val revocation: AgentDelegationRevocationHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, allowed: Boolean) {
        val workspace = workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        workspace.changeAgentAccess(allowed)
        workspaceRepository.save(workspace)
        val revokedCount = if (allowed) 0 else revokeAll(workspaceId)
        log.info(
            "외부 에이전트 허용 변경 완료: userId={}, workspaceId={}, allowed={}, count={}",
            userId,
            workspaceId,
            allowed,
            revokedCount,
        )
    }

    private fun revokeAll(workspaceId: String): Int {
        val unrevoked = delegationRepository.findUnrevokedByWorkspaceIdForUpdate(workspaceId)
        revocation.revoke(unrevoked, AgentDelegationRevokeReason.AGENT_ACCESS_DISABLED, clock.instant())
        return unrevoked.size
    }
}
