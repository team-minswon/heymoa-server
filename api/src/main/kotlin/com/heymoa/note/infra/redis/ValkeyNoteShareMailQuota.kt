package com.heymoa.note.infra.redis

import com.heymoa.note.application.NoteShareMailQuotaPort
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component

/**
 * 회의별 카운터를 `INCRBY` 로 올리고 넘으면 `DECRBY` 로 되돌립니다. 둘 다 원자적이라 잠금이 없습니다. 한도 근처에서 동시에 온
 * 요청이 함께 거절될 수는 있어도 넘치지는 않습니다.
 *
 * ponytail: 접수가 업로드·저장에서 실패해도 올린 몫을 되돌리지 않고, Valkey 가 값을 잃으면 누계가 0 부터 다시 셉니다. 둘 다
 * 남용을 막는 둑에는 해가 없어 둡니다 — 정확한 누계가 필요해지면 DB 의 recipient_count 합으로 채웁니다
 */
@Component
class ValkeyNoteShareMailQuota(private val redis: StringRedisTemplate) : NoteShareMailQuotaPort {
    override fun reserve(noteId: String, count: Int, limit: Int): Boolean {
        val key = "heymoa:note:$noteId:share-mail-recipients"
        val total = requireNotNull(redis.opsForValue().increment(key, count.toLong())) { "INCRBY 응답이 없습니다." }
        if (total <= limit) return true
        redis.opsForValue().decrement(key, count.toLong())
        return false
    }
}
