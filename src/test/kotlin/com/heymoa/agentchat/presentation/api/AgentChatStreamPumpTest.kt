package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatEventBuffer
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import com.heymoa.agentchat.infra.AgentChatMetrics
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 펌프가 **emitter 를 혼자 쓴다.** 예전에는 타이머 스레드와 중계 스레드가 같은 emitter 에 써서
 * `synchronized` 가 필요했는데, 하트비트가 여기로 들어오면서 그 락이 사라졌다.
 */
class AgentChatStreamPumpTest {
    private val buffer = AgentChatEventBuffer(
        Clock.fixed(Instant.parse("2026-08-25T00:00:00Z"), ZoneOffset.UTC),
        mockk<AgentChatMetrics>(relaxed = true),
    )

    private fun runPump(chatId: String, emitter: SseEmitter): CountDownLatch {
        val subscription = buffer.subscribe(chatId)
        val done = CountDownLatch(1)
        Executors.newSingleThreadExecutor().execute {
            pump(subscription, emitter)
            done.countDown()
        }
        return done
    }

    @Test
    fun `스트림을 닫는 프레임을 받으면 emitter 를 완료한다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        val done = runPump("c1", emitter)

        buffer.publish(AgentChatEvent("c1", 1, "message_end", """{"messageId":"m1"}"""))

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        verify(exactly = 1) { emitter.complete() }
    }

    /** `turn_started` 는 이 턴의 첫 프레임이지 마지막이 아니다. */
    @Test
    fun `turn_started 는 스트림을 안 닫는다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        val done = runPump("c1", emitter)

        buffer.publish(AgentChatEvent("c1", 2, "turn_started", """{"turnId":"0K9GVJT2C4Q2A"}"""))

        assertThat(done.await(1, TimeUnit.SECONDS)).isFalse()
        verify(exactly = 0) { emitter.complete() }
    }

    @Test
    fun `실패와 취소 프레임도 스트림을 닫는다`() {
        assertThat(STREAM_CLOSING_EVENTS).contains("turn_failed", "turn_cancelled", "message_end")
    }

    /**
     * **끊긴 연결이 턴을 죽이지 않는다.** 여기서 하는 일은 이 구독을 접는 것뿐이고, 릴레이는
     * 자기 버퍼에 계속 발행한다.
     */
    @Test
    fun `전송이 실패하면 구독만 접고 나간다`() {
        val emitter = mockk<SseEmitter>()
        every { emitter.send(any<SseEmitter.SseEventBuilder>()) } throws IOException("broken pipe")
        val done = runPump("c1", emitter)

        buffer.publish(AgentChatEvent("c1", 3, "token", """{"delta":"안"}"""))

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        // 실패한 연결에 완료를 부르지 않는다 — 이미 끊긴 소켓이다.
        verify(exactly = 0) { emitter.complete() }

        // 구독이 빠졌으므로 조용한 대화로 판정돼 버퍼가 정리된다.
        assertThat(buffer.evictIdleAt(Instant.parse("2026-08-25T01:00:00Z"))).isEqualTo(1)
    }

    /**
     * **`id:` 줄이 곧 커서다.** 빠지면 브라우저의 `Last-Event-ID` 가 비어, 재연결이 이어받을
     * 자리를 못 찾고 처음부터 다시 그린다.
     */
    @Test
    fun `모든 프레임이 id 줄을 갖는다`() {
        val rendered = renderOf(frameOf(AgentChatEvent("c1", 128, "token", """{"delta":"안"}""")))

        assertThat(rendered).contains("id:128")
        assertThat(rendered).contains("event:token")
    }

    /**
     * 하트비트는 SSE 주석이라 번호도 로그 자리도 안 먹는다. 번호를 주면 **커서가 아무 내용 없이
     * 앞으로 밀려** 재연결이 빈 구간을 이미 받은 것으로 친다.
     */
    @Test
    fun `하트비트에는 id 줄이 없다`() {
        val rendered = renderOf(frameOf(null))

        assertThat(rendered).doesNotContain("id:")
        assertThat(rendered).contains(":keepalive")
    }

    /** 선에 실제로 나가는 바이트를 본다 — 빌더의 필드를 되읽으면 거울이 된다. */
    private fun renderOf(builder: SseEmitter.SseEventBuilder): String =
        builder.build().joinToString("") { it.data.toString() }
}
