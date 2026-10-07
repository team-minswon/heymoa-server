package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.domain.AgentCredential
import org.springframework.data.jpa.repository.JpaRepository

interface AgentCredentialJpaRepository : JpaRepository<AgentCredential, String> {
    fun findByTokenDigest(tokenDigest: String): AgentCredential?

    fun findByOauthAuthorizationId(oauthAuthorizationId: String): AgentCredential?
}
