package com.heymoa.agentdelegation.application.dto

import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentDelegationStatus
import java.time.Instant

/** 연결 화면 한 줄. 상태는 조회 시각으로 계산하므로 행에는 없다. */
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

/**
 * 관리자 목록 한 줄(APP-940). 살아 있는 연결만 오고, 사용 내역·토큰 앞자리·만료 시각은 없다 — 정의가 관리자 목록을
 * 「마지막 사용 시각까지」로 정했다.
 */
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

/** 만든 직후 한 번만 나가는 결과. [token] 원문은 이 뒤로 어디서도 다시 얻을 수 없다. */
data class CreatedAgentDelegationResult(val delegation: AgentDelegationResult, val token: String)

/**
 * 요청을 들고 온 토큰이 지금 가리키는 살아 있는 위임. APP-803 의 MCP 인증이 이것으로 요청자를 정한다. [allowsTaskChanges] 가
 * 거짓이면 쓰기 도구는 실행 전에 거절한다(APP-1461).
 */
data class ActiveAgentDelegation(
    val delegationId: String,
    val userId: String,
    val workspaceId: String,
    val allowsTaskChanges: Boolean,
)

/** 연결 정보 도구가 돌려주는 것. 연결 이름은 맡긴 사람이 붙인 것이다. */
data class AgentConnectionResult(val connectionName: String, val workspaceId: String, val workspaceName: String)
