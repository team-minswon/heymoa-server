package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.redis.RedisSystemException
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.time.Duration

/** 펌프 하나가 스트림을 폴링해 emitter 로 옮긴다. 순서 — 정산이 전송보다 먼저 — 가 여기서 굳는다. */
class AgentChatStreamPumpTest {
    private val reader = mockk<AgentChatStreamReader>()
    private val settle = mockk<SettleAgentChatTurnHandler>()
    private val emitter = mockk<SseEmitter>(relaxed = true)
    private val pump = AgentChatStreamPump(reader, settle, Duration.ofMillis(100), Duration.ofMillis(10))
    private val sent = mutableListOf<String>()

    private fun frame(id: String, name: String) = StreamFrame(id, name, "{}")

    private fun recordSends() {
        every { emitter.send(any<SseEmitter.SseEventBuilder>()) } answers {
            sent += firstArg<SseEmitter.SseEventBuilder>().build().joinToString("") { it.data.toString() }
        }
    }

    @Test
    fun `message_end 는 정산한 뒤에 보내고 닫는다`() {
        val order = mutableListOf<String>()
        every { reader.range(TURN, null) } returns listOf(frame("1-0", "token"), frame("2-0", "message_end"))
        every { settle.settle(CHAT, TURN) } answers {
            order += "settle"
            true
        }
        every { emitter.send(any<SseEmitter.SseEventBuilder>()) } answers { order += "send" }

        pump.run(CHAT, TURN, null, emitter)

        assertThat(order).containsExactly("send", "settle", "send")
        verify(exactly = 1) { emitter.complete() }
    }

    @Test
    fun `error 는 정산하지만 닫지 않고 뒤따르는 turn_failed 에서 닫는다`() {
        every { reader.range(TURN, null) } returns listOf(frame("1-0", "error"))
        every { reader.range(TURN, "1-0") } returns listOf(frame("2-0", "turn_failed"))
        every { settle.settle(CHAT, TURN) } returns true
        recordSends()

        pump.run(CHAT, TURN, null, emitter)

        assertThat(sent).hasSize(2)
        assertThat(sent[0]).contains("id:1-0").contains("event:error")
        assertThat(sent[1]).contains("id:2-0").contains("event:turn_failed")
        verify(exactly = 1) { emitter.complete() }
    }

    @Test
    fun `정산이 던져도 프레임은 보낸다`() {
        every { reader.range(TURN, null) } returns listOf(frame("1-0", "message_end"))
        every { settle.settle(CHAT, TURN) } throws IllegalStateException("db down")
        recordSends()

        pump.run(CHAT, TURN, null, emitter)

        assertThat(sent.single()).contains("event:message_end")
        verify(exactly = 1) { emitter.complete() }
    }

    @Test
    fun `조용하면 하트비트를 보내고 전송이 실패하면 나간다`() {
        every { reader.range(TURN, null) } returns emptyList()
        every { emitter.send(any<SseEmitter.SseEventBuilder>()) } answers {
            sent += firstArg<SseEmitter.SseEventBuilder>().build().joinToString("") { it.data.toString() }
            throw IOException("closed")
        }

        pump.run(CHAT, TURN, null, emitter)

        assertThat(sent.single()).isEqualTo(":keepalive\n\n")
        verify(exactly = 0) { emitter.complete() }
    }

    @Test
    fun `Redis 가 던지면 닫고 나간다`() {
        every { reader.range(TURN, null) } throws RedisSystemException("down", RuntimeException())

        pump.run(CHAT, TURN, null, emitter)

        verify(exactly = 0) { emitter.send(any<SseEmitter.SseEventBuilder>()) }
        verify(exactly = 1) { emitter.complete() }
    }

    @Test
    fun `커서는 마지막으로 보낸 id 이고 하트비트는 커서를 안 옮긴다`() {
        every { reader.range(TURN, "0-0") } returns listOf(frame("1-0", "token"))
        every { reader.range(TURN, "1-0") } returnsMany
            listOf(emptyList(), emptyList(), listOf(frame("2-0", "message_end")))
        every { settle.settle(CHAT, TURN) } returns true
        recordSends()

        pump.run(CHAT, TURN, "0-0", emitter)

        assertThat(sent.first()).contains("id:1-0")
        assertThat(sent.last()).contains("id:2-0")
        verify(exactly = 0) { reader.range(TURN, null) }
    }

    companion object {
        private const val CHAT = "0K9GVJT2C4Q2A"
        private const val TURN = "0K9GVJT2C4Q3B"
    }
}
