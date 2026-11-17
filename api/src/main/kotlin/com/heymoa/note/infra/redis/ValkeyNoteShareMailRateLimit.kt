package com.heymoa.note.infra.redis

import com.heymoa.note.application.NoteShareMailRateLimitPort
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

@Component
class ValkeyNoteShareMailRateLimit(private val redis: StringRedisTemplate, private val clock: Clock) :
    NoteShareMailRateLimitPort {
    override fun trySend(userId: String, limit: Int, window: Duration): Boolean {
        val slot = clock.millis() / window.toMillis()
        val key = "heymoa:user:$userId:share-mails:$slot"
        val sent = requireNotNull(redis.opsForValue().increment(key)) { "INCR 응답이 없습니다." }
        if (sent == 1L) redis.expire(key, window)
        return sent <= limit
    }
}
