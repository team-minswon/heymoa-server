package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentCredentialRepository
import com.heymoa.agentdelegation.domain.AgentCredential
import org.springframework.stereotype.Repository

@Repository
class AgentCredentialRepositoryImpl(private val jpaRepository: AgentCredentialJpaRepository) :
    AgentCredentialRepository {
    override fun save(credential: AgentCredential): AgentCredential = jpaRepository.save(credential)

    override fun findByTokenDigest(tokenDigest: String): AgentCredential? = jpaRepository.findByTokenDigest(tokenDigest)

    override fun findByOauthAuthorizationId(authorizationId: String): AgentCredential? =
        jpaRepository.findByOauthAuthorizationId(authorizationId)
}
