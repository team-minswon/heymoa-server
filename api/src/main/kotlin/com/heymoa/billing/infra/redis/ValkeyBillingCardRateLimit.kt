package com.heymoa.billing.infra.redis

import com.heymoa.billing.application.BillingCardRateLimitPort
import com.heymoa.shared.infra.BillingProperties
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/** 문의·공유 메일 제한과 같은 시간 칸 `INCR` 이다. 칸 경계에서는 상한의 두 배까지 나갈 수 있다. 키에는 TSID 만 넣는다(카드 정보 없음). */
@Component
class ValkeyBillingCardRateLimit(private val redis: StringRedisTemplate, private val clock: Clock) :
    BillingCardRateLimitPort {
    override fun tryAcquire(userId: String, workspaceId: String, limit: BillingProperties.CardAttempt): String? {
        val user = key("user", userId, limit.userWindow)
        val workspace = key("workspace", workspaceId, limit.workspaceWindow)
        if (increment(user, limit.userWindow) > limit.perUser) return "user".also { decrement(user) }
        if (increment(workspace, limit.workspaceWindow) > limit.perWorkspace) {
            return "workspace".also { decrement(workspace, user) }
        }
        return null
    }

    private fun decrement(vararg keys: String) = keys.forEach { redis.opsForValue().decrement(it) }

    private fun key(scope: String, id: String, window: Duration) =
        "heymoa:$scope:$id:billing-card-attempts:${clock.millis() / window.toMillis()}"

    private fun increment(key: String, window: Duration): Long {
        val count = requireNotNull(redis.opsForValue().increment(key)) { "INCR 응답이 없습니다." }
        if (count == 1L) redis.expire(key, window)
        return count
    }
}
