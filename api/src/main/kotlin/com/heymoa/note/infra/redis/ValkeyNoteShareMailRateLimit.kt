package com.heymoa.note.infra.redis

import com.heymoa.note.application.NoteShareMailRateLimitPort
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/**
 * 시간 칸마다 다른 키를 `INCR` 로 올리고 결과로 판정합니다. 원자적이라 잠금이 없고, 키에 칸 번호가 들어 있어 만료를 못 걸어도
 * 다음 칸을 막지 않습니다. 칸 경계를 끼면 짧은 사이에 상한의 두 배까지 나갈 수 있습니다.
 */
@Component
class ValkeyNoteShareMailRateLimit(
    private val redis: StringRedisTemplate,
    private val clock: Clock,
) : NoteShareMailRateLimitPort {
    override fun trySend(userId: String, limit: Int, window: Duration): Boolean {
        val slot = clock.millis() / window.toMillis()
        val key = "heymoa:user:$userId:share-mails:$slot"
        val sent = requireNotNull(redis.opsForValue().increment(key)) { "INCR 응답이 없습니다." }
        if (sent == 1L) redis.expire(key, window)
        return sent <= limit
    }
}
