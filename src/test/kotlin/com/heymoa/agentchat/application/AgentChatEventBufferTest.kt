package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.infra.AgentChatMetrics
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/**
 * 이 버퍼가 **연결과 실행을 가르는 자리**다. 턴은 여기로 발행하고 끝나고, 브라우저는 언제
 * 붙든 [AgentChatEventBuffer.subscribe]로 이어받는다.
 */
class AgentChatEventBufferTest {
    private val metrics = mockk<AgentChatMetrics>(relaxed = true)
    private val instant: Instant = Instant.parse("2026-08-25T00:00:00Z")
    private fun buffer() = AgentChatEventBuffer(Clock.fixed(instant, ZoneOffset.UTC), metrics)
    private fun event(chatId: String, data: String, seq: Long = 1) = AgentChatEvent(chatId, seq, "token", data)

    @Test
    fun `붙어 있는 구독자 전부에게 같은 것이 간다`() {
        val buffer = buffer()
        val a = buffer.subscribe("c1")
        val b = buffer.subscribe("c1")

        buffer.publish(event("c1", """{"delta":"안"}"""))

        assertThat(a.poll(Duration.ZERO)?.data).isEqualTo("""{"delta":"안"}""")
        assertThat(b.poll(Duration.ZERO)?.data).isEqualTo("""{"delta":"안"}""")
    }

    /** 탭을 닫아도 턴이 계속 도는 것이 이 설계의 요점이다. 구독자 0은 오류가 아니다. */
    @Test
    fun `구독자가 없어도 발행이 안 죽는다`() {
        val buffer = buffer()

        buffer.publish(event("c1", "{}"))

        assertThat(buffer.subscribe("c1").poll(Duration.ZERO)?.data).isEqualTo("{}")
    }

    @Test
    fun `다른 대화의 이벤트는 안 온다`() {
        val buffer = buffer()
        val subscription = buffer.subscribe("c1")

        buffer.publish(event("c2", "{}"))

        assertThat(subscription.poll(Duration.ZERO)).isNull()
    }

    /** 붙는 순간과 발행하는 순간이 갈리면 그 틈의 이벤트를 새 구독자가 통째로 놓친다. */
    @Test
    fun `늦게 붙어도 버퍼에 남은 것을 순서대로 받는다`() {
        val buffer = buffer()
        buffer.publish(event("c1", """{"delta":"안"}"""))
        buffer.publish(event("c1", """{"delta":"녕"}"""))

        val subscription = buffer.subscribe("c1")

        assertThat(listOf(subscription.poll(Duration.ZERO), subscription.poll(Duration.ZERO)).map { it?.data })
            .containsExactly("""{"delta":"안"}""", """{"delta":"녕"}""")
    }

    @Test
    fun `상한을 넘으면 앞부터 버린다`() {
        val buffer = buffer()
        repeat(AgentChatEventBuffer.MAX_BUFFERED_EVENTS + 1) { buffer.publish(event("c1", "$it")) }

        val subscription = buffer.subscribe("c1")

        assertThat(subscription.poll(Duration.ZERO)?.data).isEqualTo("1")
    }

    /** 지우면 그 구독이 조용히 굶는다 — 큐는 살아 있는데 아무도 그 큐에 더 안 넣는다. */
    @Test
    fun `구독자가 붙어 있으면 안 버린다`() {
        val buffer = buffer()
        buffer.publish(event("c1", "{}"))
        buffer.subscribe("c1")

        assertThat(buffer.evictIdleAt(instant.plus(Duration.ofMinutes(10)))).isZero()
    }

    @Test
    fun `조용한 대화의 버퍼는 버린다`() {
        val buffer = buffer()
        buffer.publish(event("c1", "{}"))

        assertThat(buffer.evictIdleAt(instant.plus(Duration.ofMinutes(10)))).isEqualTo(1)
    }

    /**
     * 「답이 끝나는 순간 새로고침」이 제일 흔한 재접속이라, 보관 시간 안에는 안 버린다.
     * 바로 비우면 매끄러운 재생 대신 히스토리 재조회가 된다.
     */
    @Test
    fun `보관 시간 안이면 조용해도 안 버린다`() {
        val buffer = buffer()
        buffer.publish(event("c1", "{}"))

        assertThat(buffer.evictIdleAt(instant.plus(AgentChatEventBuffer.BUFFER_RETENTION.minusSeconds(1)))).isZero()
    }

    @Test
    fun `close 한 구독은 팬아웃 대상에서 빠진다`() {
        val buffer = buffer()
        val subscription = buffer.subscribe("c1")
        subscription.close()

        buffer.publish(event("c1", "{}"))

        assertThat(subscription.poll(Duration.ZERO)).isNull()
    }

    /**
     * 큐가 링과 같은 크기면 **꽉 찬 버퍼에 붙는 순간 여유가 0이 된다** — 밀린 512개가 큐를
     * 통째로 채우고, 그 구독자가 첫 poll을 하기 전에 이벤트가 하나만 더 나가도 곧바로 버려진다.
     * "밀린 것은 다 받았는데 그다음이 비어 있는" 제일 헷갈리는 실패다.
     */
    @Test
    fun `꽉 찬 버퍼에 붙어도 그 뒤 이벤트를 안 잃는다`() {
        val buffer = buffer()
        repeat(AgentChatEventBuffer.MAX_BUFFERED_EVENTS) { buffer.publish(event("c1", "$it")) }

        val subscription = buffer.subscribe("c1")
        buffer.publish(event("c1", "뒤"))

        val received = generateSequence { subscription.poll(Duration.ZERO) }.map { it.data }.toList()
        assertThat(received).hasSize(AgentChatEventBuffer.MAX_BUFFERED_EVENTS + 1).last().isEqualTo("뒤")
    }
}
