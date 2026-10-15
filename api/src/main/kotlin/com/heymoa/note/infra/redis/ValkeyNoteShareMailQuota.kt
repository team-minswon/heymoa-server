package com.heymoa.note.infra.redis

import com.heymoa.note.application.NoteShareMailQuotaPort
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/**
 * 카운터를 `INCRBY` 로 올리고 결과로 판정합니다. 원자적이라 잠금이 없습니다. 회의록 누계는 넘으면 `DECRBY` 로 되돌려, 한도
 * 근처에서 동시에 온 요청이 함께 거절될 수는 있어도 넘치지는 않습니다. 보낸 사람 횟수는 시간 칸마다 키가 달라 만료를 못 걸어도
 * 다음 칸을 막지 않습니다.
 *
 * ponytail: Valkey 가 값을 잃으면 누계가 0 부터 다시 셉니다. 남용을 막는 둑에는 해가 없어 둡니다 — 정확한 누계가
 * 필요해지면 DB 의 recipient_count 합으로 채웁니다
 */
@Component
class ValkeyNoteShareMailQuota(
    private val redis: StringRedisTemplate,
    private val clock: Clock,
) : NoteShareMailQuotaPort {
    override fun trySend(userId: String, limit: Int, window: Duration): Boolean {
        val slot = clock.millis() / window.toMillis()
        val key = "heymoa:user:$userId:share-mails:$slot"
        val sent = requireNotNull(redis.opsForValue().increment(key)) { "INCR 응답이 없습니다." }
        if (sent == 1L) redis.expire(key, window)
        return sent <= limit
    }

    override fun reserve(noteId: String, count: Int, limit: Int): Boolean {
        val total = requireNotNull(redis.opsForValue().increment(key(noteId), count.toLong())) { "INCRBY 응답이 없습니다." }
        if (total <= limit) return true
        release(noteId, count)
        return false
    }

    override fun release(noteId: String, count: Int) {
        redis.opsForValue().decrement(key(noteId), count.toLong())
    }

    private fun key(noteId: String) = "heymoa:note:$noteId:share-mail-recipients"
}
