package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentDelegationRepository
import com.heymoa.agentdelegation.domain.AgentDelegation
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class AgentDelegationRepositoryImpl(private val jpaRepository: AgentDelegationJpaRepository) :
    AgentDelegationRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값(사용·만료·회수)만 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다.
     * `findByIdForUpdate` 로 이미 잠가 읽은 행이면 그 인스턴스를 그대로 갱신하고, 잠금은 그대로다.
     */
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
