package com.heymoa.agentdelegation.presentation.api.dto

import com.heymoa.agentdelegation.application.dto.WorkspaceAgentDelegationProjection
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import java.time.Instant

/** 관리자 목록 한 줄. 토큰 앞자리·사용 내역·만료 시각은 싣지 않는다 — 정의가 목록을 「마지막 사용 시각까지」로 정했다. */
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
