package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 외부 에이전트 위임의 JPA 매핑이다. 규칙은 도메인 모델 [AgentDelegation] 이 갖고, 여기는 열과 id 부여만 안다. */
@Entity
@Table(name = "agent_delegations")
class AgentDelegationEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val userId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    @Column(length = AgentDelegation.MAX_NAME_LENGTH, nullable = false)
    val name: String,
    expiresAt: Instant,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val credentialKind: AgentCredentialKind,
    @Column(nullable = false, updatable = false)
    val allowsTaskChanges: Boolean,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    var lastUsedAt: Instant? = null
        protected set

    @Column(nullable = false)
    var expiresAt: Instant = expiresAt
        protected set

    var revokedAt: Instant? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    var revokeReason: AgentDelegationRevokeReason? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. `updatable = false` 인 열은 처음 저장할 때만 쓰인다. */
    fun reflect(delegation: AgentDelegation) {
        lastUsedAt = delegation.lastUsedAt
        expiresAt = delegation.expiresAt
        revokedAt = delegation.revokedAt
        revokeReason = delegation.revokeReason
    }

    fun toDomain(): AgentDelegation = AgentDelegation.restore(
        id = requireNotNull(id) { "저장되지 않은 위임 엔티티는 도메인 모델로 옮길 수 없습니다" },
        userId = userId,
        workspaceId = workspaceId,
        name = name,
        expiresAt = expiresAt,
        lastUsedAt = lastUsedAt,
        revokedAt = revokedAt,
        revokeReason = revokeReason,
        createdAt = createdAt,
        updatedAt = updatedAt,
        credentialKind = credentialKind,
        allowsTaskChanges = allowsTaskChanges,
    )

    companion object {
        fun from(delegation: AgentDelegation): AgentDelegationEntity = AgentDelegationEntity(
            delegation.userId,
            delegation.workspaceId,
            delegation.name,
            delegation.expiresAt,
            delegation.credentialKind,
            delegation.allowsTaskChanges,
        )
            .also { it.reflect(delegation) }
    }
}
