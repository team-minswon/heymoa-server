package com.heymoa.agentchat.infra.redis

import com.heymoa.agentchat.application.AgentChatStreamWritePort
import org.slf4j.LoggerFactory
import org.springframework.data.redis.connection.RedisStreamCommands.TrimOptions
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions
import org.springframework.data.redis.connection.stream.MapRecord
import org.springframework.data.redis.connection.stream.RecordId
import org.springframework.data.redis.core.RedisOperations
import org.springframework.data.redis.core.SessionCallback
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.time.Clock

/**
 * server 가 쓰는 것은 둘뿐이다 — `turn_failed` · `turn_cancelled` 프레임과 취소 키.
 * Redis 예외는 그대로 올린다.
 */
@Component
class AgentChatStreamWriter(
    private val redis: StringRedisTemplate,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : AgentChatStreamWritePort {
    private val log = LoggerFactory.getLogger(javaClass)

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

    /**
     * `SET heymoa:turn:{turnId}:cancel {epochMs} EX 600` 뒤에 `PUBLISH heymoa:turn-cancel` (PRO-72).
     * **키가 먼저다** — 알림을 받은 ai 가 키를 못 보는 순간이 없게. `SET` 실패는 그대로 올리고 알리지 않는다.
     * 알림 실패는 삼킨다: 키가 있으니 ai 의 주기 확인이 줍고, ai 는 프레임을 쓸 때마다 키를 본다.
     */
    override fun markCancelled(turnId: String) {
        val cancelledAt = clock.millis()
        redis.opsForValue().set(AgentChatStreamKeys.cancelKey(turnId), cancelledAt.toString(), AgentChatStreamKeys.TTL)
        try {
            val notice = objectMapper.writeValueAsString(mapOf("turnId" to turnId, "cancelledAt" to cancelledAt))
            redis.convertAndSend(AgentChatStreamKeys.CANCEL_CHANNEL, notice)
        } catch (e: Exception) {
            log.warn("취소 알림 발행 실패: turnId={}, exception={}", turnId, e.javaClass.simpleName)
        }
    }
}
