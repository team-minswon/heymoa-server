package com.heymoa.agentdelegation.application.dto

import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import java.time.Instant

data class AgentDelegationUsageProjection(
    val usageId: String,
    val toolName: String,
    val outcome: AgentDelegationUsageOutcome,
    val resultCount: Int?,
    val occurredAt: Instant,
)

data class AgentDelegationUsagesResult(val items: List<AgentDelegationUsageProjection>, val hasMore: Boolean) {
    val nextOccurredAt: Instant? get() = if (hasMore) items.lastOrNull()?.occurredAt else null

    val nextUsageId: String? get() = if (hasMore) items.lastOrNull()?.usageId else null
}
