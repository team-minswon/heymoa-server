package com.heymoa.agentchat.infra.redis

import com.heymoa.agentchat.application.AgentChatStreamWritePort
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
class AgentChatStreamWriter(private val redis: StringRedisTemplate) : AgentChatStreamWritePort {
    /** `XADD MAXLEN ~ 20000 * event data` + `EXPIRE 600` 을 파이프라인 하나로. entry id 를 돌려준다. */
    override fun append(turnId: String, name: String, data: String): String {
        val key = AgentChatStreamKeys.streamKey(turnId)
        val record = MapRecord.create(key, mapOf("event" to name, "data" to data))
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
    override fun markCancelled(turnId: String) {
        redis.opsForValue().set(AgentChatStreamKeys.cancelKey(turnId), "1", AgentChatStreamKeys.TTL)
    }
}
