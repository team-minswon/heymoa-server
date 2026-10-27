package com.heymoa.agentdelegation.presentation.api.dto

import com.heymoa.agentdelegation.application.dto.AgentDelegationResult
import com.heymoa.agentdelegation.application.dto.AgentDelegationUsagesResult
import com.heymoa.agentdelegation.application.dto.CreatedAgentDelegationResult
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentDelegationStatus
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import java.time.Instant

data class AgentDelegationResponse(
    val delegationId: String,
    val name: String,
    val workspaceId: String,
    val workspaceName: String,
    val credentialKind: AgentCredentialKind,
    val allowTaskChanges: Boolean,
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
            credentialKind = result.credentialKind,
            allowTaskChanges = result.allowsTaskChanges,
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

/** 본문(인자·결과)은 없다 — 표에도 없다. 어느 도구를 몇 건 돌려줬는지만 나간다. */
data class AgentDelegationUsageResponse(
    val usageId: String,
    val toolName: String,
    val outcome: AgentDelegationUsageOutcome,
    val resultCount: Int?,
    val occurredAt: Instant,
)

data class AgentDelegationUsagesResponse(
    val usages: List<AgentDelegationUsageResponse>,
    val hasMore: Boolean,
    val nextOccurredAt: Instant?,
    val nextUsageId: String?,
) {
    companion object {
        fun from(result: AgentDelegationUsagesResult) = AgentDelegationUsagesResponse(
            usages = result.items.map {
                AgentDelegationUsageResponse(it.usageId, it.toolName, it.outcome, it.resultCount, it.occurredAt)
            },
            hasMore = result.hasMore,
            nextOccurredAt = result.nextOccurredAt,
            nextUsageId = result.nextUsageId,
        )
    }
}
