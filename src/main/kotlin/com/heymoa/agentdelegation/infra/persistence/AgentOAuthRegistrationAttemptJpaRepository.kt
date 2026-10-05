package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.domain.AgentOAuthRegistrationAttempt
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface AgentOAuthRegistrationAttemptJpaRepository : JpaRepository<AgentOAuthRegistrationAttempt, String> {
    fun countByAttemptedAtAfter(after: Instant): Long

    fun countByIpAndAttemptedAtAfter(ip: String, after: Instant): Long

    fun findFirstByAttemptedAtAfterOrderByAttemptedAtAsc(after: Instant): AgentOAuthRegistrationAttempt?

    fun findFirstByIpAndAttemptedAtAfterOrderByAttemptedAtAsc(
        ip: String,
        after: Instant,
    ): AgentOAuthRegistrationAttempt?

    @Modifying
    @Query("delete from AgentOAuthRegistrationAttempt a where a.attemptedAt < :before")
    fun deleteByAttemptedAtBefore(before: Instant): Int
}
