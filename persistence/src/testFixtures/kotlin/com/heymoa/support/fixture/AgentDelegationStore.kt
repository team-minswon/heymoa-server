package com.heymoa.support.fixture

import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import com.heymoa.agentdelegation.infra.persistence.AgentCredentialJpaRepository
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationJpaRepository
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationUsageJpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class AgentDelegationStore(
    private val delegationJpaRepository: AgentDelegationJpaRepository,
    private val credentialJpaRepository: AgentCredentialJpaRepository,
    private val usageJpaRepository: AgentDelegationUsageJpaRepository,
) {
    fun findAllDelegations(): List<AgentDelegation> = delegationJpaRepository.findAll().map { it.toDomain() }

    fun findDelegationById(id: String): Optional<AgentDelegation> =
        delegationJpaRepository.findById(id).map { it.toDomain() }

    fun findDelegationByIdOrNull(id: String): AgentDelegation? = delegationJpaRepository.findByIdOrNull(id)?.toDomain()

    fun findAllCredentials(): List<AgentCredential> = credentialJpaRepository.findAll().map { it.toDomain() }

    fun findCredentialByTokenDigest(digest: String): AgentCredential? =
        credentialJpaRepository.findByTokenDigest(digest)?.toDomain()

    fun findCredentialByOauthAuthorizationId(authorizationId: String): AgentCredential? =
        credentialJpaRepository.findByOauthAuthorizationId(authorizationId)?.toDomain()

    fun findAllUsages(): List<AgentDelegationUsage> = usageJpaRepository.findAll().map { it.toDomain() }
}
