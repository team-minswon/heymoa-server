package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.dto.WorkspaceAgentDelegationProjection
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WorkspaceAgentDelegationRow @QueryProjection constructor(
    val delegationId: String,
    val name: String,
    val credentialKind: AgentCredentialKind,
    val allowsTaskChanges: Boolean,
    val userId: String,
    val userName: String,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
) {
    fun toProjection(): WorkspaceAgentDelegationProjection = WorkspaceAgentDelegationProjection(
        delegationId,
        name,
        credentialKind,
        allowsTaskChanges,
        userId,
        userName,
        createdAt,
        lastUsedAt,
    )
}
