package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentOAuthRegistrationAttempt
import java.time.Instant

interface AgentOAuthRegistrationAttemptRepository {
    fun save(attempt: AgentOAuthRegistrationAttempt): AgentOAuthRegistrationAttempt

    fun countSince(since: Instant, ip: String? = null): Long

    fun findOldestSince(since: Instant, ip: String? = null): AgentOAuthRegistrationAttempt?

    fun deleteBefore(before: Instant): Long
}
