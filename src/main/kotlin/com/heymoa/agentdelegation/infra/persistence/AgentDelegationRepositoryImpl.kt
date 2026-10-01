package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentDelegationRepository
import com.heymoa.agentdelegation.domain.AgentDelegation
import org.springframework.stereotype.Repository

@Repository
class AgentDelegationRepositoryImpl(private val jpaRepository: AgentDelegationJpaRepository) :
    AgentDelegationRepository {
    override fun save(delegation: AgentDelegation): AgentDelegation = jpaRepository.save(delegation)

    override fun findByIdForUpdate(id: String): AgentDelegation? = jpaRepository.findByIdForUpdate(id)

    override fun findByIdAndUserIdForUpdate(id: String, userId: String): AgentDelegation? =
        jpaRepository.findByIdAndUserIdForUpdate(id, userId)

    override fun findUnrevokedByWorkspaceIdAndUserIdForUpdate(
        workspaceId: String,
        userId: String,
    ): List<AgentDelegation> = jpaRepository.findUnrevokedByWorkspaceIdAndUserIdForUpdate(workspaceId, userId)
}
