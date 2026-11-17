package com.heymoa.feedback.infra.redis

import com.heymoa.feedback.application.FeedbackRateLimitPort
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

@Component
class ValkeyFeedbackRateLimit(private val redis: StringRedisTemplate, private val clock: Clock) :
    FeedbackRateLimitPort {
    override fun trySubmit(userId: String, limit: Int, window: Duration): Boolean {
        val slot = clock.millis() / window.toMillis()
        val key = "heymoa:user:$userId:feedbacks:$slot"
        val count = requireNotNull(redis.opsForValue().increment(key)) { "INCR 응답이 없습니다." }
        if (count == 1L) redis.expire(key, window)
        return count <= limit
    }
}
