package com.heymoa.agentdelegation.application.dto

import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentDelegationStatus
import java.time.Instant

data class AgentDelegationProjection(
    val delegationId: String,
    val name: String,
    val workspaceId: String,
    val workspaceName: String,
    val credentialKind: AgentCredentialKind,
    val allowsTaskChanges: Boolean,
    val tokenHint: String?,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
    val expiresAt: Instant,
    val revokedAt: Instant?,
    val revokeReason: AgentDelegationRevokeReason?,
)

data class WorkspaceAgentDelegationProjection(
    val delegationId: String,
    val name: String,
    val credentialKind: AgentCredentialKind,
    val allowsTaskChanges: Boolean,
    val userId: String,
    val userName: String,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
)

data class AgentDelegationResult(
    val delegationId: String,
    val name: String,
    val workspaceId: String,
    val workspaceName: String,
    val credentialKind: AgentCredentialKind,
    val allowsTaskChanges: Boolean,
    val tokenHint: String?,
    val status: AgentDelegationStatus,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
    val expiresAt: Instant,
    val revokedAt: Instant?,
    val revokeReason: AgentDelegationRevokeReason?,
) {
    companion object {
        fun from(row: AgentDelegationProjection, now: Instant) = AgentDelegationResult(
            delegationId = row.delegationId,
            name = row.name,
            workspaceId = row.workspaceId,
            workspaceName = row.workspaceName,
            credentialKind = row.credentialKind,
            allowsTaskChanges = row.allowsTaskChanges,
            tokenHint = row.tokenHint,
            status = AgentDelegationStatus.of(row.revokedAt, row.expiresAt, now),
            createdAt = row.createdAt,
            lastUsedAt = row.lastUsedAt,
            expiresAt = row.expiresAt,
            revokedAt = row.revokedAt,
            revokeReason = row.revokeReason,
        )

        fun from(delegation: AgentDelegation, workspaceName: String, credential: AgentCredential, now: Instant) =
            AgentDelegationResult(
                delegationId = requireNotNull(delegation.id),
                name = delegation.name,
                workspaceId = delegation.workspaceId,
                workspaceName = workspaceName,
                credentialKind = credential.kind,
                allowsTaskChanges = delegation.allowsTaskChanges,
                tokenHint = credential.tokenHint,
                status = delegation.status(now),
                createdAt = delegation.createdAt,
                lastUsedAt = delegation.lastUsedAt,
                expiresAt = delegation.expiresAt,
                revokedAt = delegation.revokedAt,
                revokeReason = delegation.revokeReason,
            )
    }
}

data class CreatedAgentDelegationResult(val delegation: AgentDelegationResult, val token: String)

data class ActiveAgentDelegation(
    val delegationId: String,
    val userId: String,
    val workspaceId: String,
    val allowsTaskChanges: Boolean,
)

data class AgentConnectionResult(val connectionName: String, val workspaceId: String, val workspaceName: String)
