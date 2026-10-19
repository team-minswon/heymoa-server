package com.heymoa.feedback.infra.redis

import com.heymoa.feedback.application.FeedbackRateLimitPort
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/** 시간 칸마다 다른 키를 `INCR` 로 올려 판정한다. 공유 메일 제한과 같은 방식이고, 칸 경계에서는 상한의 두 배까지 나갈 수 있다. */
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
