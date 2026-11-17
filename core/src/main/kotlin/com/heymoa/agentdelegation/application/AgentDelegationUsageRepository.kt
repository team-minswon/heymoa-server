package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import java.time.Instant

interface AgentDelegationUsageRepository {
    fun save(usage: AgentDelegationUsage): AgentDelegationUsage

    fun countSince(delegationId: String, since: Instant): Long

    fun findOldestSince(delegationId: String, since: Instant): AgentDelegationUsage?
}
