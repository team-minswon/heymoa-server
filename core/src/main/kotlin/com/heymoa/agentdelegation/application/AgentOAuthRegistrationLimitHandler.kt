package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentOAuthRegistrationAttempt
import com.heymoa.shared.infra.AgentOAuthProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant

@Component
class AgentOAuthRegistrationLimitHandler(
    private val repository: AgentOAuthRegistrationAttemptRepository,
    private val properties: AgentOAuthProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun tryAcquire(ip: String, now: Instant): Duration? {
        val limits = properties.registration
        val retryAfter = retryAfter(now, limits.perIpWindow, limits.perIp, ip, "ip")
            ?: retryAfter(now, limits.totalWindow, limits.total, null, "total")
        if (retryAfter == null) repository.save(AgentOAuthRegistrationAttempt(ip, now))
        return retryAfter
    }

    private fun retryAfter(now: Instant, window: Duration, limit: Int, ip: String?, scope: String): Duration? {
        val since = now.minus(window)
        val count = repository.countSince(since, ip)
        if (count < limit) return null
        log.warn("외부 에이전트 클라이언트 등록 거절: reason=rate_limited, limit={}, count={}", scope, count)
        val oldest = checkNotNull(repository.findOldestSince(since, ip))
        return Duration.between(now, oldest.attemptedAt.plus(window)).coerceAtLeast(Duration.ofSeconds(1))
    }
}
