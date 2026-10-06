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
 * 위임을 증명하는 연결 자격. 위임 하나에 자격은 하나다.
 *
 * - 개인 토큰([AgentCredentialKind.PERSONAL_TOKEN]): 원문은 저장하지 않는다 — digest 로 찾고, 화면에는 [tokenHint] 만 보인다
 * - OAuth([AgentCredentialKind.OAUTH], APP-886): 토큰은 SAS 인가 기록에 digest 로 있고, 자격은 그 기록([oauthAuthorizationId])과
 *   등록 클라이언트([oauthRegisteredClientId])를 가리킨다. 인가 기록이 정리돼도 자격은 「이 클라이언트로 연결이 생긴 적
 *   있음」의 근거로 남는다
 *
 * 회수·만료를 따로 갖지 않는다. 그 판정은 [AgentDelegation] 하나가 지고, 자격은 어느 위임을 가리키는지만 안다.
 * 종류마다 채우는 열은 DB CHECK 가 지킨다.
 */
@Entity
@Table(name = "agent_credentials")
class AgentCredential private constructor(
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
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    companion object {
        fun personalToken(delegationId: String, tokenDigest: String, tokenHint: String): AgentCredential =
            AgentCredential(delegationId, AgentCredentialKind.PERSONAL_TOKEN, tokenDigest, tokenHint, null, null)

        fun oauth(delegationId: String, registeredClientId: String, authorizationId: String): AgentCredential =
            AgentCredential(delegationId, AgentCredentialKind.OAUTH, null, null, registeredClientId, authorizationId)
    }
}

enum class AgentCredentialKind { PERSONAL_TOKEN, OAUTH }
