package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentDelegationUsageRepository
import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AgentDelegationUsageRepositoryImpl(private val jpaRepository: AgentDelegationUsageJpaRepository) :
    AgentDelegationUsageRepository {
    override fun save(usage: AgentDelegationUsage): AgentDelegationUsage =
        jpaRepository.save(AgentDelegationUsageEntity.from(usage)).toDomain()

    override fun countSince(delegationId: String, since: Instant): Long =
        jpaRepository.countByDelegationIdAndOccurredAtAfter(delegationId, since)

    override fun findOldestSince(delegationId: String, since: Instant): AgentDelegationUsage? =
        jpaRepository.findFirstByDelegationIdAndOccurredAtAfterOrderByOccurredAtAsc(delegationId, since)?.toDomain()
}
