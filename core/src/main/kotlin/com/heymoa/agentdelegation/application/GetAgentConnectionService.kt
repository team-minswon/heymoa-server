package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.agentdelegation.application.dto.AgentConnectionResult
import com.heymoa.workspace.application.WorkspaceRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentConnectionService(
    private val delegationRepository: AgentDelegationRepository,
    private val workspaceRepository: WorkspaceRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(active: ActiveAgentDelegation): AgentConnectionResult {
        val delegation = checkNotNull(delegationRepository.findById(active.delegationId))
        val workspace = checkNotNull(workspaceRepository.findById(active.workspaceId))
        return AgentConnectionResult(delegation.name, active.workspaceId, workspace.name)
    }
}
