package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant

/**
 * 위임별 요청 상한과 사용 내역. MCP 인증 필터가 요청 앞뒤로 부른다.
 *
 * 상한은 DB 에서 센다 — server 태스크가 여럿이라 메모리로 세면 태스크 수만큼 상한이 늘어난다(APP-776 과 같은 판단).
 * ponytail: 세고 나서 쓰기까지 잠그지 않아, 같은 순간에 몰린 요청은 상한을 몇 건 넘길 수 있다. 남용을 막는 데엔
 * 충분하고, 정확히 맞춰야 할 일이 생기면 위임 행 락 안에서 센다.
 */
@Component
class AgentDelegationUsageHandler(private val repository: AgentDelegationUsageRepository) {
    /** 상한 안이면 null, 넘었으면 다시 시도할 수 있을 때까지 남은 시간. */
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
        /**
         * 위임 하나당 분당 150회(APP-852). 처음엔 60회였는데(APP-803) 회의 전사를 쪽마다 이어 읽게 된 뒤로 회의 여러 개를
         * 훑으면 모자랐다. 호출마다 드는 외부 비용은 없고, 막을 것은 새어 나간 토큰과 폭주하는 에이전트다.
         */
        const val LIMIT_PER_WINDOW = 150
        val WINDOW: Duration = Duration.ofMinutes(1)
    }
}
