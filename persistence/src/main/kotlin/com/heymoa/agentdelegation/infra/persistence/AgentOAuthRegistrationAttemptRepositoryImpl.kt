package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentOAuthRegistrationAttemptRepository
import com.heymoa.agentdelegation.domain.AgentOAuthRegistrationAttempt
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AgentOAuthRegistrationAttemptRepositoryImpl(
    private val jpaRepository: AgentOAuthRegistrationAttemptJpaRepository,
) : AgentOAuthRegistrationAttemptRepository {
    override fun save(attempt: AgentOAuthRegistrationAttempt): AgentOAuthRegistrationAttempt =
        jpaRepository.save(AgentOAuthRegistrationAttemptEntity.from(attempt)).toDomain()

    override fun countSince(since: Instant, ip: String?): Long = if (ip == null) {
        jpaRepository.countByAttemptedAtAfter(since)
    } else {
        jpaRepository.countByIpAndAttemptedAtAfter(ip, since)
    }

    override fun findOldestSince(since: Instant, ip: String?): AgentOAuthRegistrationAttempt? = if (ip == null) {
        jpaRepository.findFirstByAttemptedAtAfterOrderByAttemptedAtAsc(since)?.toDomain()
    } else {
        jpaRepository.findFirstByIpAndAttemptedAtAfterOrderByAttemptedAtAsc(ip, since)?.toDomain()
    }

    override fun deleteBefore(before: Instant): Long = jpaRepository.deleteByAttemptedAtBefore(before).toLong()
}
