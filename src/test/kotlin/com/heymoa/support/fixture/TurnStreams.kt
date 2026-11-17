package com.heymoa.support.fixture

import com.heymoa.agentchat.infra.redis.AgentChatStreamKeys
import org.springframework.data.domain.Range
import org.springframework.data.redis.connection.stream.MapRecord
import org.springframework.data.redis.connection.stream.RecordId
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

@Component
class TurnStreams(private val redis: StringRedisTemplate) {
    fun xadd(turnId: String, frame: Frame): String = redis.opsForStream<String, String>()
        .add(MapRecord.create(AgentChatStreamKeys.streamKey(turnId), fields(frame)))
        .let { requireNotNull(it).value }

    fun xadd(turnId: String, vararg frames: Frame): List<String> = frames.map { xadd(turnId, it) }

    fun xaddAt(turnId: String, epochMs: Long, frame: Frame): String = redis.opsForStream<String, String>()
        .add(MapRecord.create(AgentChatStreamKeys.streamKey(turnId), fields(frame)).withId(RecordId.of("$epochMs-0")))
        .let { requireNotNull(it).value }

    fun xaddRaw(turnId: String, fields: Map<String, String>): String = redis.opsForStream<String, String>()
        .add(MapRecord.create(AgentChatStreamKeys.streamKey(turnId), fields))
        .let { requireNotNull(it).value }

    fun frames(turnId: String): List<Frame> = redis.opsForStream<String, String>()
        .range(AgentChatStreamKeys.streamKey(turnId), Range.unbounded())
        .orEmpty()
        .map { Frame(requireNotNull(it.value["event"]), requireNotNull(it.value["data"])) }

    fun names(turnId: String): List<String> = frames(turnId).map { it.name }

    fun last(turnId: String): Frame? = frames(turnId).lastOrNull()

    fun exists(turnId: String): Boolean = redis.hasKey(AgentChatStreamKeys.streamKey(turnId))

    fun ttlSeconds(turnId: String): Long = redis.getExpire(AgentChatStreamKeys.streamKey(turnId), TimeUnit.SECONDS)

    fun corrupt(turnId: String) {
        redis.delete(AgentChatStreamKeys.streamKey(turnId))
        redis.opsForValue().set(AgentChatStreamKeys.streamKey(turnId), "not-a-stream")
    }

    fun cancelRequested(turnId: String): Boolean = redis.hasKey(AgentChatStreamKeys.cancelKey(turnId))

    fun cancelTtlSeconds(turnId: String): Long =
        redis.getExpire(AgentChatStreamKeys.cancelKey(turnId), TimeUnit.SECONDS)

    private fun fields(frame: Frame) = mapOf("event" to frame.name, "data" to frame.data)
}
