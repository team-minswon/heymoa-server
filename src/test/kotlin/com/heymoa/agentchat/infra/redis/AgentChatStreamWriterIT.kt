package com.heymoa.agentchat.infra.redis

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.Frame
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.fixture.TurnStreams
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.listener.ChannelTopic
import org.springframework.data.redis.listener.RedisMessageListenerContainer
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class AgentChatStreamWriterIT(
    private val writer: AgentChatStreamWriter,
    private val streams: TurnStreams,
    private val redis: StringRedisTemplate,
    private val redisConnectionFactory: RedisConnectionFactory,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {
    private fun turnId() = TestTsid.of(UUID.randomUUID().toString())

    @Test
    fun `프레임을 붙이고 entry id 를 돌려주며 TTL 을 건다`() {
        val turnId = turnId()

        val id = writer.append(turnId, "turn_failed", """{"turnId":"$turnId"}""")

        assertThat(id).matches("\\d+-\\d+")
        assertThat(streams.frames(turnId)).containsExactly(Frame("turn_failed", """{"turnId":"$turnId"}"""))
        assertThat(streams.ttlSeconds(turnId)).isBetween(1, AgentChatStreamKeys.TTL.seconds)
    }

    /** `XADD` 는 TTL 을 안 갱신한다(실측). 매번 `EXPIRE` 를 같이 보내야 종료 프레임까지 살아 있다. */
    @Test
    fun `ai 가 쓴 스트림 뒤에 붙여도 TTL 이 다시 걸린다`() {
        val turnId = turnId()
        streams.xadd(turnId, AgentChatFrames.token("안"))
        assertThat(streams.ttlSeconds(turnId)).isEqualTo(-1)

        writer.append(turnId, "turn_cancelled", """{"turnId":"$turnId"}""")

        assertThat(streams.names(turnId)).containsExactly("token", "turn_cancelled")
        assertThat(streams.ttlSeconds(turnId)).isBetween(1, AgentChatStreamKeys.TTL.seconds)
    }

    @Test
    fun `취소 키를 TTL 과 함께 세운다`() {
        val turnId = turnId()

        writer.markCancelled(turnId)

        assertThat(streams.cancelRequested(turnId)).isTrue()
        assertThat(streams.cancelTtlSeconds(turnId)).isBetween(1, AgentChatStreamKeys.TTL.seconds)
    }

    /** 알림을 받은 순간 키가 이미 있어야 한다 — 받는 쪽이 키를 다시 볼 때 놓치지 않게 (PRO-72). */
    @Test
    fun `취소 알림은 키를 세운 뒤에 턴 id 와 시각을 싣고 간다`() {
        val received = LinkedBlockingQueue<Pair<Map<*, *>, String?>>()
        val container = RedisMessageListenerContainer().apply {
            setConnectionFactory(redisConnectionFactory)
            addMessageListener(
                { message, _ ->
                    val body = objectMapper.readValue(message.body, Map::class.java)
                    received.add(
                        body to redis.opsForValue().get(AgentChatStreamKeys.cancelKey(body["turnId"] as String)),
                    )
                },
                ChannelTopic(AgentChatStreamKeys.CANCEL_CHANNEL),
            )
            afterPropertiesSet()
            start()
        }
        try {
            // 구독은 비동기로 붙는다. 닿을 때까지 다시 보낸다 — 같은 턴의 취소는 여러 번 가도 된다
            val turnId = turnId()
            val deadline = Instant.now().plusSeconds(10)
            var got: Pair<Map<*, *>, String?>? = null
            while (got == null && Instant.now().isBefore(deadline)) {
                writer.markCancelled(turnId)
                got = received.poll(Duration.ofMillis(300).toMillis(), TimeUnit.MILLISECONDS)
            }

            val (body, keyAtReceipt) = requireNotNull(got)
            assertThat(body["turnId"]).isEqualTo(turnId)
            assertThat(keyAtReceipt).isNotNull()
            assertThat((body["cancelledAt"] as Number).toLong()).isLessThanOrEqualTo(keyAtReceipt!!.toLong())
        } finally {
            container.stop()
            container.destroy()
        }
    }
}
