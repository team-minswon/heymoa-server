package com.heymoa.agentdelegation.presentation.api.dto

import com.heymoa.agentdelegation.application.dto.WorkspaceAgentDelegationProjection
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import java.time.Instant

data class WorkspaceAgentDelegationResponse(
    val delegationId: String,
    val name: String,
    val credentialKind: AgentCredentialKind,
    val allowTaskChanges: Boolean,
    val userId: String,
    val userName: String,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
) {
    companion object {
        fun from(projection: WorkspaceAgentDelegationProjection) = WorkspaceAgentDelegationResponse(
            delegationId = projection.delegationId,
            name = projection.name,
            credentialKind = projection.credentialKind,
            allowTaskChanges = projection.allowsTaskChanges,
            userId = projection.userId,
            userName = projection.userName,
            createdAt = projection.createdAt,
            lastUsedAt = projection.lastUsedAt,
        )
    }
}

data class WorkspaceAgentDelegationsResponse(val delegations: List<WorkspaceAgentDelegationResponse>)
