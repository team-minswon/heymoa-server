package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.WorkspaceAgentDelegationProjection
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class GetWorkspaceAgentDelegationsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val queryDao: AgentDelegationQueryDao,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): List<WorkspaceAgentDelegationProjection> {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        return queryDao.findActiveByWorkspaceId(workspaceId, clock.instant())
    }
}
