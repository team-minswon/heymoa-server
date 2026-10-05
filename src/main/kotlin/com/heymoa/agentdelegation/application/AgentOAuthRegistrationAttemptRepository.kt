package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentOAuthRegistrationAttempt
import java.time.Instant

interface AgentOAuthRegistrationAttemptRepository {
    fun save(attempt: AgentOAuthRegistrationAttempt): AgentOAuthRegistrationAttempt

    fun countSince(since: Instant, ip: String? = null): Long

    /** 창 안에서 가장 오래된 것. 그것이 창을 벗어나는 시각이 다음 자리가 나는 시각이다. */
    fun findOldestSince(since: Instant, ip: String? = null): AgentOAuthRegistrationAttempt?

    fun deleteBefore(before: Instant): Long
}
