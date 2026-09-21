package com.heymoa.agentchat.infra.redis

import org.springframework.data.redis.connection.RedisStreamCommands.TrimOptions
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions
import org.springframework.data.redis.connection.stream.MapRecord
import org.springframework.data.redis.connection.stream.RecordId
import org.springframework.data.redis.core.RedisOperations
import org.springframework.data.redis.core.SessionCallback
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component

/**
 * server 가 쓰는 것은 둘뿐이다 — `turn_failed` · `turn_cancelled` 프레임과 취소 키.
 * Redis 예외는 그대로 올린다.
 */
@Component
class AgentChatStreamWriter(private val redis: StringRedisTemplate) {
    /** `XADD MAXLEN ~ 20000 * event data` + `EXPIRE 600` 을 파이프라인 하나로. entry id 를 돌려준다. */
    fun append(turnId: String, name: String, data: String): String {
        val key = AgentChatStreamKeys.streamKey(turnId)
        val record = MapRecord.create(key, mapOf("event" to name, "data" to data))
        // `maxlen(..).approximateTrimming(true)` 이 Spring Data Redis 4 에서 deprecated 됐다.
        // 옛 형태와 **드라이버가 보는 상태가 같다** — 둘 다 `getMaxlen()=20000`·`isApproximateTrimming()=true`
        // 라 나가는 명령이 `XADD MAXLEN ~ N` 으로 동일하다.
        val options = XAddOptions.trim(TrimOptions.maxLen(AgentChatStreamKeys.MAX_LEN).approximate())
        val results = redis.executePipelined(
            object : SessionCallback<Any?> {
                override fun <K : Any, V : Any> execute(operations: RedisOperations<K, V>): Any? {
                    @Suppress("UNCHECKED_CAST")
                    val ops = operations as RedisOperations<String, String>
                    ops.opsForStream<String, String>().add(record, options)
                    ops.expire(key, AgentChatStreamKeys.TTL)
                    return null
                }
            },
        )
        return (results.first() as RecordId).value
    }

    /** `SET heymoa:turn:{turnId}:cancel 1 EX 600`. ai 가 다음 프레임을 쓰기 전에 본다. */
    fun markCancelled(turnId: String) {
        redis.opsForValue().set(AgentChatStreamKeys.cancelKey(turnId), "1", AgentChatStreamKeys.TTL)
    }
}
