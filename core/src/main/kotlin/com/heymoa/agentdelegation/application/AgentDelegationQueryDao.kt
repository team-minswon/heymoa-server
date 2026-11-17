package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentDelegationProjection
import com.heymoa.agentdelegation.application.dto.AgentDelegationUsageProjection
import com.heymoa.agentdelegation.application.dto.WorkspaceAgentDelegationProjection
import java.time.Instant

interface AgentDelegationQueryDao {
    fun findAllByUserId(userId: String): List<AgentDelegationProjection>

    fun findActiveByWorkspaceId(workspaceId: String, now: Instant): List<WorkspaceAgentDelegationProjection>

    fun findUsages(
        delegationId: String,
        limit: Long,
        afterOccurredAt: Instant?,
        afterUsageId: String?,
    ): List<AgentDelegationUsageProjection>
}
