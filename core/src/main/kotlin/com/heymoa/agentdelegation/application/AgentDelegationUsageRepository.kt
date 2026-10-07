package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import java.time.Instant

interface AgentDelegationUsageRepository {
    fun save(usage: AgentDelegationUsage): AgentDelegationUsage

    fun countSince(delegationId: String, since: Instant): Long

    /** 창 안에서 가장 오래된 것. 그것이 창을 벗어나는 시각이 다음 자리가 나는 시각이다. */
    fun findOldestSince(delegationId: String, since: Instant): AgentDelegationUsage?
}
