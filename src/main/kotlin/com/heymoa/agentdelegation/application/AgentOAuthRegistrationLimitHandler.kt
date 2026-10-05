package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentOAuthRegistrationAttempt
import com.heymoa.agentdelegation.infra.oauth.AgentOAuthProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant

/**
 * 외부 에이전트 클라이언트 자체 등록 상한(APP-885). 누구나 부를 수 있는 엔드포인트라 등록 행이 마구 쌓이지 않게 막는다.
 *
 * DB 에서 센다 — server 태스크가 여럿이라 메모리로 세면 태스크 수만큼 상한이 늘어난다(APP-776 과 같은 판단).
 * 통과한 시도는 등록 성공 여부와 상관없이 기록한다 — 거절당할 요청을 되풀이하는 것도 남용이다.
 * ponytail: 세고 나서 쓰기까지 잠그지 않아, 같은 순간에 몰린 요청은 상한을 몇 건 넘길 수 있다. 남용을 막는 데엔 충분하다.
 */
@Component
class AgentOAuthRegistrationLimitHandler(
    private val repository: AgentOAuthRegistrationAttemptRepository,
    private val properties: AgentOAuthProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 상한 안이면 시도를 기록하고 null, 넘었으면 다시 시도할 수 있을 때까지 남은 시간. */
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
