package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

interface AgentDelegationUsageJpaRepository : JpaRepository<AgentDelegationUsage, String> {
    fun countByDelegationIdAndOccurredAtAfter(delegationId: String, after: Instant): Long

    fun findFirstByDelegationIdAndOccurredAtAfterOrderByOccurredAtAsc(
        delegationId: String,
        after: Instant,
    ): AgentDelegationUsage?
}
