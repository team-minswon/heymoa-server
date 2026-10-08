package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.agentdelegation.application.dto.AgentConnectionResult
import com.heymoa.workspace.application.WorkspaceRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 외부 에이전트가 「지금 어디에 연결돼 있나」를 묻는다. 프로젝트 기억은 읽지 않는다. */
@Service
class GetAgentConnectionService(
    private val delegationRepository: AgentDelegationRepository,
    private val workspaceRepository: WorkspaceRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(active: ActiveAgentDelegation): AgentConnectionResult {
        // 인증 필터가 방금 살아 있다고 판정한 위임이라 없을 수 없다
        val delegation = checkNotNull(delegationRepository.findById(active.delegationId))
        val workspace = checkNotNull(workspaceRepository.findById(active.workspaceId))
        return AgentConnectionResult(delegation.name, active.workspaceId, workspace.name)
    }
}
