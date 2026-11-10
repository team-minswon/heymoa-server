package com.heymoa.agentchat.infra.redis

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.ValueOperations
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** 취소 키가 정본이고 알림은 가속이다 (PRO-72). 키 먼저, 알림 나중, 알림 실패는 취소를 실패시키지 않는다. */
class AgentChatStreamWriterTest {
    private val turnId = "0K9GVJT2C4Q3B"
    private val now = Instant.parse("2026-11-09T08:00:00Z")
    private val values = mockk<ValueOperations<String, String>>(relaxed = true)
    private val redis = mockk<StringRedisTemplate> {
        every { opsForValue() } returns values
        every { convertAndSend(any(), any()) } returns 1L
    }
    private val writer = AgentChatStreamWriter(redis, JsonMapper.builder().build(), Clock.fixed(now, ZoneOffset.UTC))

    @Test
    fun `키에 시각을 담아 먼저 세우고 그 뒤에 턴 id 를 알린다`() {
        writer.markCancelled(turnId)

        verifyOrder {
            values.set(AgentChatStreamKeys.cancelKey(turnId), now.toEpochMilli().toString(), AgentChatStreamKeys.TTL)
            redis.convertAndSend(
                AgentChatStreamKeys.CANCEL_CHANNEL,
                """{"turnId":"$turnId","cancelledAt":${now.toEpochMilli()}}""",
            )
        }
    }

    @Test
    fun `알림 발행이 실패해도 취소는 실패하지 않는다`() {
        every { redis.convertAndSend(any(), any()) } throws RedisConnectionFailureException("down")

        assertThatCode { writer.markCancelled(turnId) }.doesNotThrowAnyException()
        verify { values.set(AgentChatStreamKeys.cancelKey(turnId), any(), AgentChatStreamKeys.TTL) }
    }

    @Test
    fun `키를 못 세우면 그대로 올리고 알리지 않는다`() {
        every { values.set(any(), any(), any<java.time.Duration>()) } throws RedisConnectionFailureException("down")

        assertThatThrownBy { writer.markCancelled(turnId) }.isInstanceOf(RedisConnectionFailureException::class.java)
        verify(exactly = 0) { redis.convertAndSend(any(), any()) }
    }
}
