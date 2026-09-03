package com.heymoa.support.fixture

import com.heymoa.agentchat.infra.redis.AgentChatStreamKeys
import org.springframework.data.domain.Range
import org.springframework.data.redis.connection.stream.MapRecord
import org.springframework.data.redis.connection.stream.RecordId
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/**
 * 턴 스트림을 **ai 대신** 쓰고 읽는다. 검사가 프레임을 `XADD` 하고, 정산이 남긴 꼬리를 읽는다.
 *
 * 리더·라이터를 안 쓰는 이유: 검증 대상이 그 둘이라 같은 코드로 준비하면 거울이 된다.
 */
@Component
class TurnStreams(private val redis: StringRedisTemplate) {
    fun xadd(turnId: String, frame: Frame): String = redis.opsForStream<String, String>()
        .add(MapRecord.create(AgentChatStreamKeys.streamKey(turnId), fields(frame)))
        .let { requireNotNull(it).value }

    fun xadd(turnId: String, vararg frames: Frame): List<String> = frames.map { xadd(turnId, it) }

    /** entry id 의 ms 를 직접 정한다. 워치독이 「꼬리가 언제 것인가」를 재는 검사가 쓴다. */
    fun xaddAt(turnId: String, epochMs: Long, frame: Frame): String = redis.opsForStream<String, String>()
        .add(MapRecord.create(AgentChatStreamKeys.streamKey(turnId), fields(frame)).withId(RecordId.of("$epochMs-0")))
        .let { requireNotNull(it).value }

    /** 계약 밖 엔트리. 리더가 죽지 않고 건너뛰는지를 보는 검사가 쓴다. */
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

    /** 키를 문자열로 덮어 `XRANGE` 가 `WRONGTYPE` 으로 던지게 한다. **실제 Redis 예외**를 내는 가장 싼 길이다. */
    fun corrupt(turnId: String) {
        redis.delete(AgentChatStreamKeys.streamKey(turnId))
        redis.opsForValue().set(AgentChatStreamKeys.streamKey(turnId), "not-a-stream")
    }

    fun cancelRequested(turnId: String): Boolean = redis.hasKey(AgentChatStreamKeys.cancelKey(turnId))

    fun cancelTtlSeconds(turnId: String): Long =
        redis.getExpire(AgentChatStreamKeys.cancelKey(turnId), TimeUnit.SECONDS)

    private fun fields(frame: Frame) = mapOf("event" to frame.name, "data" to frame.data)
}
