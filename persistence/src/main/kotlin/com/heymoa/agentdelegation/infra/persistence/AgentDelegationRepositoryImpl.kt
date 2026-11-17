package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentDelegationRepository
import com.heymoa.agentdelegation.domain.AgentDelegation
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class AgentDelegationRepositoryImpl(private val jpaRepository: AgentDelegationJpaRepository) :
    AgentDelegationRepository {
    override fun save(delegation: AgentDelegation): AgentDelegation {
        val entity = delegation.id
            ?.let { id -> requireNotNull(jpaRepository.findByIdOrNull(id)) { "위임이 없습니다: id=$id" } }
            ?.also { it.reflect(delegation) }
            ?: AgentDelegationEntity.from(delegation)
        return jpaRepository.save(entity).toDomain()
    }

    override fun findById(id: String): AgentDelegation? = jpaRepository.findByIdOrNull(id)?.toDomain()

    override fun existsByIdAndUserId(id: String, userId: String): Boolean =
        jpaRepository.existsByIdAndUserId(id, userId)

    override fun findByIdForUpdate(id: String): AgentDelegation? = jpaRepository.findByIdForUpdate(id)?.toDomain()

    override fun findByIdAndUserIdForUpdate(id: String, userId: String): AgentDelegation? =
        jpaRepository.findByIdAndUserIdForUpdate(id, userId)?.toDomain()

    override fun findUnrevokedByWorkspaceIdAndUserIdForUpdate(
        workspaceId: String,
        userId: String,
    ): List<AgentDelegation> =
        jpaRepository.findUnrevokedByWorkspaceIdAndUserIdForUpdate(workspaceId, userId).map { it.toDomain() }

    override fun findUnrevokedByWorkspaceIdForUpdate(workspaceId: String): List<AgentDelegation> =
        jpaRepository.findUnrevokedByWorkspaceIdForUpdate(workspaceId).map { it.toDomain() }
}
