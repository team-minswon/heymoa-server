package com.heymoa.notification.infra.redis

import com.heymoa.notification.application.MailUnsubscribeRateLimitPort
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

@Component
class ValkeyMailUnsubscribeRateLimit(private val redis: StringRedisTemplate, private val clock: Clock) :
    MailUnsubscribeRateLimitPort {
    override fun tryAcquire(userId: String, limit: Int, window: Duration): Boolean {
        val slot = clock.millis() / window.toMillis()
        val key = "heymoa:user:$userId:mail-unsubscribe:$slot"
        val count = requireNotNull(redis.opsForValue().increment(key)) { "INCR 응답이 없습니다." }
        if (count == 1L) redis.expire(key, window)
        return count <= limit
    }
}
