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

@Component
class AgentChatStreamReader(private val redis: StringRedisTemplate) : AgentChatStreamReadPort {
    private val log = LoggerFactory.getLogger(javaClass)

    private val reported: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>() {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>) =
                    size > REPORTED_CAPACITY
            },
        ),
    )

    override fun range(turnId: String, after: String?, count: Int): List<StreamFrame> =
        redis.opsForStream<String, String>()
            .read(
                StreamReadOptions.empty().count(count.toLong()),
                StreamOffset.create(AgentChatStreamKeys.streamKey(turnId), ReadOffset.from(after ?: BEGINNING)),
            )
            .orEmpty()
            .mapNotNull(::frameOf)

    override fun readAll(turnId: String): List<StreamFrame> = redis.opsForStream<String, String>()
        .range(AgentChatStreamKeys.streamKey(turnId), Range.unbounded())
        .orEmpty()
        .mapNotNull(::frameOf)

    override fun tail(turnId: String): StreamFrame? = redis.opsForStream<String, String>()
        .reverseRange(AgentChatStreamKeys.streamKey(turnId), Range.unbounded(), Limit.limit().count(1))
        .orEmpty()
        .firstNotNullOfOrNull(::frameOf)

    override fun heartbeatToken(turnId: String): String? =
        redis.opsForValue().get(AgentChatStreamKeys.heartbeatKey(turnId))

    override fun exists(turnId: String): Boolean = redis.hasKey(AgentChatStreamKeys.streamKey(turnId))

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

        /** 어떤 entry id 보다도 작습니다. Redis 의 최소 유효 id 가 `0-1` 입니다. */
        private const val BEGINNING = "0-0"
    }
}
