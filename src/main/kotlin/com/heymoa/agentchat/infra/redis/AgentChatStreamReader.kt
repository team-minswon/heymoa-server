package com.heymoa.agentchat.infra.redis

import com.heymoa.agentchat.application.dto.StreamFrame
import org.slf4j.LoggerFactory
import org.springframework.data.domain.Range
import org.springframework.data.redis.connection.Limit
import org.springframework.data.redis.connection.stream.MapRecord
import org.springframework.data.redis.connection.stream.ReadOffset
import org.springframework.data.redis.connection.stream.StreamOffset
import org.springframework.data.redis.connection.stream.StreamReadOptions
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component

/**
 * 턴 스트림을 읽는다. Redis 예외는 **그대로 올린다** — 부르는 쪽이 자기 실패 모드로 접는다.
 */
@Component
class AgentChatStreamReader(private val redis: StringRedisTemplate) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** `XREAD COUNT n STREAMS key after`. **[after] 는 안 주고 그 뒤부터**다. 없으면 처음부터. */
    fun range(turnId: String, after: String?, count: Int = DEFAULT_COUNT): List<StreamFrame> =
        redis.opsForStream<String, String>()
            .read(
                StreamReadOptions.empty().count(count.toLong()),
                StreamOffset.create(AgentChatStreamKeys.streamKey(turnId), ReadOffset.from(after ?: BEGINNING)),
            )
            .orEmpty()
            .mapNotNull(::frameOf)

    /** 정산용. `XRANGE key - +` 상한 없이. */
    fun readAll(turnId: String): List<StreamFrame> = redis.opsForStream<String, String>()
        .range(AgentChatStreamKeys.streamKey(turnId), Range.unbounded())
        .orEmpty()
        .mapNotNull(::frameOf)

    /** `XREVRANGE key + - COUNT 1`. 키가 없으면 null. */
    fun tail(turnId: String): StreamFrame? = redis.opsForStream<String, String>()
        .reverseRange(AgentChatStreamKeys.streamKey(turnId), Range.unbounded(), Limit.limit().count(1))
        .orEmpty()
        .firstNotNullOfOrNull(::frameOf)

    fun exists(turnId: String): Boolean = redis.hasKey(AgentChatStreamKeys.streamKey(turnId))

    /** 계약 밖 엔트리는 버리고 warn 한다. 프레임 하나 때문에 리더가 죽으면 그 턴이 통째로 안 흐른다. */
    private fun frameOf(record: MapRecord<String, String, String>): StreamFrame? {
        val name = record.value["event"]
        val data = record.value["data"]
        if (name == null || data == null) {
            log.warn("계약 밖 스트림 엔트리를 버립니다: stream={}, id={}", record.stream, record.id)
            return null
        }
        return StreamFrame(record.id.value, name, data)
    }

    companion object {
        private const val DEFAULT_COUNT = 200

        /** 어떤 entry id 보다도 작다 — 최소 유효 id 가 `0-1` 이다. */
        private const val BEGINNING = "0-0"
    }
}
