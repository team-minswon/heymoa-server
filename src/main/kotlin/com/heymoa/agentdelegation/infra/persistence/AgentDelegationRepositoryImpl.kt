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

    override fun existsByIdAndUserId(id: String, userId: String): Boolean =
        jpaRepository.existsByIdAndUserId(id, userId)

    override fun findByIdForUpdate(id: String): AgentDelegation? = jpaRepository.findByIdForUpdate(id)

    override fun findByIdAndUserIdForUpdate(id: String, userId: String): AgentDelegation? =
        jpaRepository.findByIdAndUserIdForUpdate(id, userId)

    override fun findUnrevokedByWorkspaceIdAndUserIdForUpdate(
        workspaceId: String,
        userId: String,
    ): List<AgentDelegation> = jpaRepository.findUnrevokedByWorkspaceIdAndUserIdForUpdate(workspaceId, userId)

    override fun findUnrevokedByWorkspaceIdForUpdate(workspaceId: String): List<AgentDelegation> =
        jpaRepository.findUnrevokedByWorkspaceIdForUpdate(workspaceId)
}
