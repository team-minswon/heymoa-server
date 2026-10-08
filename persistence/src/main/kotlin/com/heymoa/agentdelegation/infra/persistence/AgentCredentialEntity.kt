package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 위임 연결 자격의 JPA 매핑이다. 규칙은 도메인 모델 [AgentCredential] 이 갖는다. 한 번 넣으면 바뀌지 않아 `reflect` 가 없다. */
@Entity
@Table(name = "agent_credentials")
class AgentCredentialEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val delegationId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val kind: AgentCredentialKind,
    @Column(length = 64, updatable = false)
    val tokenDigest: String?,
    @Column(length = 16, updatable = false)
    val tokenHint: String?,
    @Column(length = 100, updatable = false)
    val oauthRegisteredClientId: String?,
    @Column(length = 100, updatable = false)
    val oauthAuthorizationId: String?,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    fun toDomain(): AgentCredential = AgentCredential.restore(
        id = requireNotNull(id) { "저장되지 않은 자격 엔티티는 도메인 모델로 옮길 수 없습니다" },
        delegationId = delegationId,
        kind = kind,
        tokenDigest = tokenDigest,
        tokenHint = tokenHint,
        oauthRegisteredClientId = oauthRegisteredClientId,
        oauthAuthorizationId = oauthAuthorizationId,
    )

    companion object {
        fun from(credential: AgentCredential): AgentCredentialEntity = AgentCredentialEntity(
            credential.delegationId,
            credential.kind,
            credential.tokenDigest,
            credential.tokenHint,
            credential.oauthRegisteredClientId,
            credential.oauthAuthorizationId,
        )
    }
}
