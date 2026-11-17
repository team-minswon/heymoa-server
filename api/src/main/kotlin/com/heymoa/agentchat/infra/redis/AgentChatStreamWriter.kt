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

@Component
class AgentChatStreamWriter(
    private val redis: StringRedisTemplate,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : AgentChatStreamWritePort {
    private val log = LoggerFactory.getLogger(javaClass)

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

    /** 키를 먼저 세우고 알립니다(알림을 받은 ai 가 키를 못 보는 순간이 없게). 알림 실패는 삼킵니다. ai 가 키를 주기적으로 봅니다. */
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
