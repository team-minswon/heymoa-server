package com.heymoa.agentdelegation.domain

import java.time.Instant

class AgentDelegationUsage(
    val delegationId: String,
    val toolName: String?,
    val outcome: AgentDelegationUsageOutcome,
    val resultCount: Int?,
    val durationMs: Long,
    val occurredAt: Instant,
    val id: String? = null,
)

enum class AgentDelegationUsageOutcome { SUCCEEDED, FAILED }
