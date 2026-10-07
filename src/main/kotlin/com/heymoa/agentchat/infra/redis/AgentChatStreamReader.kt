package com.heymoa.agentchat.infra.redis

import com.heymoa.agentchat.application.AgentChatStreamReadPort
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
import java.util.Collections

/**
 * 턴 스트림을 읽는다. Redis 예외는 그대로 올린다 — 부르는 쪽이 자기 실패 모드로 접는다.
 */
@Component
class AgentChatStreamReader(private val redis: StringRedisTemplate) : AgentChatStreamReadPort {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 이미 알린 계약 밖 엔트리. 정산·재생·펌프가 같은 엔트리를 되읽으므로 한 번만 알린다. 오래된 것부터 밀려난다. */
    private val reported: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>() {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>) =
                    size > REPORTED_CAPACITY
            },
        ),
    )

    /** `XREAD COUNT n STREAMS key after`. [after] 는 안 주고 그 뒤부터다. 없으면 처음부터. */
    override fun range(turnId: String, after: String?, count: Int): List<StreamFrame> =
        redis.opsForStream<String, String>()
            .read(
                StreamReadOptions.empty().count(count.toLong()),
                StreamOffset.create(AgentChatStreamKeys.streamKey(turnId), ReadOffset.from(after ?: BEGINNING)),
            )
            .orEmpty()
            .mapNotNull(::frameOf)

    /** 정산용. `XRANGE key - +` 상한 없이. */
    override fun readAll(turnId: String): List<StreamFrame> = redis.opsForStream<String, String>()
        .range(AgentChatStreamKeys.streamKey(turnId), Range.unbounded())
        .orEmpty()
        .mapNotNull(::frameOf)

    /** `XREVRANGE key + - COUNT 1`. 키가 없으면 null. */
    override fun tail(turnId: String): StreamFrame? = redis.opsForStream<String, String>()
        .reverseRange(AgentChatStreamKeys.streamKey(turnId), Range.unbounded(), Limit.limit().count(1))
        .orEmpty()
        .firstNotNullOfOrNull(::frameOf)

    /** AI202가 반환한 실행 token입니다. TTL·갱신·삭제는 AI가 소유합니다. */
    override fun heartbeatToken(turnId: String): String? =
        redis.opsForValue().get(AgentChatStreamKeys.heartbeatKey(turnId))

    override fun exists(turnId: String): Boolean = redis.hasKey(AgentChatStreamKeys.streamKey(turnId))

    /** 계약 밖 엔트리는 버리고 warn 한다. 프레임 하나 때문에 리더가 죽으면 그 턴이 통째로 안 흐른다. */
    private fun frameOf(record: MapRecord<String, String, String>): StreamFrame? {
        val name = record.value["event"]
        val data = record.value["data"]
        if (name == null || data == null) {
            if (reported.add("${record.stream}/${record.id.value}")) {
                log.warn("계약 밖 스트림 엔트리 무시: stream={}, recordId={}", record.stream, record.id.value)
            }
            return null
        }
        return StreamFrame(record.id.value, name, data)
    }

    companion object {
        private const val REPORTED_CAPACITY = 256

        /** 어떤 entry id 보다도 작다 — 최소 유효 id 가 `0-1` 이다. */
        private const val BEGINNING = "0-0"
    }
}
