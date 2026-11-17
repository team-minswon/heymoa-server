package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.dto.AgentDelegationUsageProjection
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class AgentDelegationUsageRow @QueryProjection constructor(
    val usageId: String,
    val toolName: String,
    val outcome: AgentDelegationUsageOutcome,
    val resultCount: Int?,
    val occurredAt: Instant,
) {
    fun toProjection(): AgentDelegationUsageProjection =
        AgentDelegationUsageProjection(usageId, toolName, outcome, resultCount, occurredAt)
}
