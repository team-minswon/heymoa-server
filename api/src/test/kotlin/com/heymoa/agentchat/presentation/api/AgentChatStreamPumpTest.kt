package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.SettleAgentChatTurnHandler
import com.heymoa.agentchat.application.Settler
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.data.redis.RedisSystemException
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random

class AgentChatStreamPumpTest {
    private val reader = mockk<AgentChatStreamReader>()
    private val settle = mockk<SettleAgentChatTurnHandler>()

    private val turnRepository = mockk<AgentChatTurnRepository>()
    private val emitter = mockk<SseEmitter>(relaxed = true)
    private val clock = MovableClock()

    private val middle = object : Random() {
        override fun nextBits(bitCount: Int): Int = 0

        override fun nextLong(until: Long): Long = until / 2
    }
    private val pump = AgentChatStreamPump(
        reader,
        settle,
        turnRepository,
        Duration.ofMillis(100),
        Duration.ofMillis(10),
        clock,
        middle,
    )
    private val sent = mutableListOf<String>()

    @BeforeEach
    fun givenLiveTurn() {
        every { turnRepository.findById(TURN) } returns turnOf(AgentChatTurnStatus.IN_PROGRESS)
    }

    private fun frame(id: String, name: String) = StreamFrame(id, name, "{}")

    private fun turnOf(state: AgentChatTurnStatus) = mockk<AgentChatTurn> { every { status } returns state }

    private fun recordSendsUntilKeepalive() {
        every { emitter.send(any<SseEmitter.SseEventBuilder>()) } answers {
            val data = firstArg<SseEmitter.SseEventBuilder>().build().joinToString("") { it.data.toString() }
            sent += data
            if (data.startsWith(":keepalive")) throw IOException("closed")
        }
    }

    private fun recordSends() {
        every { emitter.send(any<SseEmitter.SseEventBuilder>()) } answers {
            sent += firstArg<SseEmitter.SseEventBuilder>().build().joinToString("") { it.data.toString() }
        }
    }

    @Test
    fun `message_end 는 정산한 뒤에 보내고 닫는다`() {
        val order = mutableListOf<String>()
        every { reader.range(TURN, null) } returns listOf(frame("1-0", "token"), frame("2-0", "message_end"))
        every { settle.settle(CHAT, TURN, Settler.PUMP) } answers {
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
        every { settle.settle(CHAT, TURN, Settler.PUMP) } returns true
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
        every { settle.settle(CHAT, TURN, Settler.PUMP) } throws IllegalStateException("db down")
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
    fun `커서 뒤가 비었고 턴이 굳었으면 꼬리를 다시 보내고 닫는다`() {
        every { reader.range(TURN, "9-0") } returns emptyList()
        every { turnRepository.findById(TURN) } returns turnOf(AgentChatTurnStatus.COMPLETED)
        every { reader.tail(TURN) } returns frame("9-0", "message_end")
        recordSends()

        pump.run(CHAT, TURN, "9-0", emitter)

        assertThat(sent.single()).contains("id:9-0").contains("event:message_end")
        verify(exactly = 1) { emitter.complete() }
    }

    @Test
    fun `굳었는데 꼬리가 종료 프레임이 아니면 그냥 닫는다`() {
        every { reader.range(TURN, "9-0") } returns emptyList()
        every { turnRepository.findById(TURN) } returns turnOf(AgentChatTurnStatus.COMPLETED)
        every { reader.tail(TURN) } returns frame("9-0", "token")
        recordSends()

        pump.run(CHAT, TURN, "9-0", emitter)

        assertThat(sent).isEmpty()
        verify(exactly = 1) { emitter.complete() }
    }

    @Test
    fun `구독 중 턴 행이 지워지면 하트비트 한 번 안에 닫는다`() {
        every { reader.range(TURN, null) } returns emptyList()
        every { turnRepository.findById(TURN) } returns null
        recordSendsUntilKeepalive()

        pump.run(CHAT, TURN, null, emitter)

        assertThat(sent).isEmpty()
        verify(exactly = 1) { emitter.complete() }
    }

    @Test
    fun `승인 대기인데 꼬리가 승인 카드면 카드를 다시 보내고 닫는다`() {
        every { reader.range(TURN, "9-0") } returns emptyList()
        every { turnRepository.findById(TURN) } returns turnOf(AgentChatTurnStatus.WAITING_APPROVAL)
        every { reader.tail(TURN) } returns frame("9-0", "tool_approval_request")
        recordSendsUntilKeepalive()

        pump.run(CHAT, TURN, "9-0", emitter)

        assertThat(sent.single()).contains("id:9-0").contains("event:tool_approval_request")
        verify(exactly = 1) { emitter.complete() }
    }

    @Test
    fun `턴 조회가 던져도 스트림을 안 닫는다`() {
        every { reader.range(TURN, null) } returns emptyList()
        every { turnRepository.findById(TURN) } throws IllegalStateException("db down")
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
        every { settle.settle(CHAT, TURN, Settler.PUMP) } returns true
        recordSends()

        pump.run(CHAT, TURN, "0-0", emitter)

        assertThat(sent.first()).contains("id:1-0")
        assertThat(sent.last()).contains("id:2-0")
        verify(exactly = 0) { reader.range(TURN, null) }
    }

    private fun tokensEverySecond() {
        var n = 0
        every { settle.settle(CHAT, TURN, Settler.PUMP) } returns true
        every { reader.range(TURN, any()) } answers {
            clock.advance(Duration.ofSeconds(1))
            n++
            listOf(frame("$n-0", if (n < 20) "token" else "message_end"))
        }
    }

    private fun recordCompletion(): () -> Instant? {
        var at: Instant? = null
        every { emitter.complete() } answers { at = clock.instant() }
        return { at }
    }

    @Test
    fun `ALB 가 나를 빼면 제 기한에 끝 프레임 없이 닫는다`() {
        tokensEverySecond()
        val completedAt = recordCompletion()
        recordSends()
        val drainedAt = clock.instant()

        pump.onDraining()
        pump.run(CHAT, TURN, null, emitter)

        assertThat(completedAt()).isEqualTo(drainedAt.plusSeconds(5))
        assertThat(sent).hasSize(5).allMatch { it.contains("event:token") }
        verify(exactly = 1) { emitter.complete() }
        verify(exactly = 0) { settle.settle(any(), any(), Settler.PUMP) }
    }

    @Test
    fun `컨텍스트가 닫히면 2초 창 안에 끝 프레임 없이 닫는다`() {
        tokensEverySecond()
        val completedAt = recordCompletion()
        recordSends()
        val closedAt = clock.instant()

        pump.onDraining()
        pump.onShutdown()
        pump.run(CHAT, TURN, null, emitter)

        assertThat(completedAt()).isEqualTo(closedAt.plusSeconds(1))
        assertThat(sent).hasSize(1).allMatch { it.contains("event:token") }
    }

    private class MovableClock : Clock() {
        private var now = Instant.parse("2026-09-29T08:00:00Z")

        fun advance(by: Duration) {
            now = now.plus(by)
        }

        override fun instant(): Instant = now

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }

    companion object {
        private const val CHAT = "0K9GVJT2C4Q2A"
        private const val TURN = "0K9GVJT2C4Q3B"
    }
}
