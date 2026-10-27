package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.dto.AgentDelegationProjection
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [AgentDelegationProjection] 으로 나간다. */
data class AgentDelegationRow @QueryProjection constructor(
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
) {
    fun toProjection(): AgentDelegationProjection = AgentDelegationProjection(
        delegationId,
        name,
        workspaceId,
        workspaceName,
        credentialKind,
        allowsTaskChanges,
        tokenHint,
        createdAt,
        lastUsedAt,
        expiresAt,
        revokedAt,
        revokeReason,
    )
}
