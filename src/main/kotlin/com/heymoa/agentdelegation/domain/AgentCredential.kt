package com.heymoa.agentdelegation.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 위임을 증명하는 연결 자격. 토큰 원문은 저장하지 않는다 — digest 로 찾고, 화면에는 [tokenHint] 만 보인다.
 *
 * 회수·만료를 따로 갖지 않는다. 그 판정은 [AgentDelegation] 하나가 지고, 자격은 어느 위임을 가리키는지만 안다.
 */
@Entity
@Table(name = "agent_credentials")
class AgentCredential private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val delegationId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val kind: AgentCredentialKind,
    @Column(length = 64, nullable = false, updatable = false)
    val tokenDigest: String,
    @Column(length = 16, nullable = false, updatable = false)
    val tokenHint: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    companion object {
        fun personalToken(delegationId: String, tokenDigest: String, tokenHint: String): AgentCredential =
            AgentCredential(delegationId, AgentCredentialKind.PERSONAL_TOKEN, tokenDigest, tokenHint)
    }
}

enum class AgentCredentialKind { PERSONAL_TOKEN }
