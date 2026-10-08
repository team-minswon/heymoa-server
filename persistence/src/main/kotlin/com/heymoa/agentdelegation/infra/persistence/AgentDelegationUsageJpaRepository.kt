package com.heymoa.agentdelegation.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

interface AgentDelegationUsageJpaRepository : JpaRepository<AgentDelegationUsageEntity, String> {
    fun countByDelegationIdAndOccurredAtAfter(delegationId: String, after: Instant): Long

    fun findFirstByDelegationIdAndOccurredAtAfterOrderByOccurredAtAsc(
        delegationId: String,
        after: Instant,
    ): AgentDelegationUsageEntity?
}
