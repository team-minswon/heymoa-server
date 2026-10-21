package com.heymoa.notification.infra.redis

import com.heymoa.notification.application.MailUnsubscribeRateLimitPort
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/** `ValkeyNoteShareMailRateLimit` 와 같은 칸별 `INCR`. 칸 경계를 끼면 짧은 사이에 상한의 두 배까지 받을 수 있다. */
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
