package com.heymoa.agentdelegation.presentation.api.dto

import com.heymoa.agentdelegation.application.dto.AgentDelegationResult
import com.heymoa.agentdelegation.application.dto.CreatedAgentDelegationResult
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentDelegationStatus
import java.time.Instant

data class AgentDelegationResponse(
    val delegationId: String,
    val name: String,
    val workspaceId: String,
    val workspaceName: String,
    val tokenHint: String?,
    val status: AgentDelegationStatus,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
    val expiresAt: Instant,
    val revokedAt: Instant?,
    val revokeReason: AgentDelegationRevokeReason?,
) {
    companion object {
        fun from(result: AgentDelegationResult) = AgentDelegationResponse(
            delegationId = result.delegationId,
            name = result.name,
            workspaceId = result.workspaceId,
            workspaceName = result.workspaceName,
            tokenHint = result.tokenHint,
            status = result.status,
            createdAt = result.createdAt,
            lastUsedAt = result.lastUsedAt,
            expiresAt = result.expiresAt,
            revokedAt = result.revokedAt,
            revokeReason = result.revokeReason,
        )
    }
}

data class AgentDelegationsResponse(val delegations: List<AgentDelegationResponse>)

/** [token] 원문이 나가는 유일한 응답이다. */
data class CreatedAgentDelegationResponse(val delegation: AgentDelegationResponse, val token: String) {
    companion object {
        fun from(result: CreatedAgentDelegationResult) =
            CreatedAgentDelegationResponse(AgentDelegationResponse.from(result.delegation), result.token)
    }
}
