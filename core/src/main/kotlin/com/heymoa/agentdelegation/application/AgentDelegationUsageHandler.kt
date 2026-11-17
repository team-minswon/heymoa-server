package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant

@Component
class AgentDelegationUsageHandler(private val repository: AgentDelegationUsageRepository) {
    @Transactional(readOnly = true)
    fun retryAfter(delegationId: String, now: Instant): Duration? {
        val windowStart = now.minus(WINDOW)
        if (repository.countSince(delegationId, windowStart) < LIMIT_PER_WINDOW) return null
        val oldest = checkNotNull(repository.findOldestSince(delegationId, windowStart))
        return Duration.between(now, oldest.occurredAt.plus(WINDOW)).coerceAtLeast(Duration.ofSeconds(1))
    }

    @Transactional
    fun record(
        delegationId: String,
        toolName: String?,
        outcome: AgentDelegationUsageOutcome,
        resultCount: Int?,
        durationMs: Long,
        occurredAt: Instant,
    ) {
        repository.save(AgentDelegationUsage(delegationId, toolName, outcome, resultCount, durationMs, occurredAt))
    }

    companion object {
        const val LIMIT_PER_WINDOW = 150
        val WINDOW: Duration = Duration.ofMinutes(1)
    }
}
