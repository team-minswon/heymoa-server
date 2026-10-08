package com.heymoa.agentdelegation.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface AgentCredentialJpaRepository : JpaRepository<AgentCredentialEntity, String> {
    fun findByTokenDigest(tokenDigest: String): AgentCredentialEntity?

    fun findByOauthAuthorizationId(oauthAuthorizationId: String): AgentCredentialEntity?
}
