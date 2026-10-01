package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentDelegationRepository
import com.heymoa.agentdelegation.domain.AgentDelegation
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class AgentDelegationRepositoryImpl(private val jpaRepository: AgentDelegationJpaRepository) :
    AgentDelegationRepository {
    override fun save(delegation: AgentDelegation): AgentDelegation = jpaRepository.save(delegation)

    override fun findById(id: String): AgentDelegation? = jpaRepository.findByIdOrNull(id)

    override fun findByIdAndUserId(id: String, userId: String): AgentDelegation? =
        jpaRepository.findByIdAndUserId(id, userId)

    override fun findUnrevokedByWorkspaceIdAndUserId(workspaceId: String, userId: String): List<AgentDelegation> =
        jpaRepository.findByWorkspaceIdAndUserIdAndRevokedAtIsNull(workspaceId, userId)
}
