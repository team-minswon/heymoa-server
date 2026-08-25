package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.infra.AgentChatMetrics
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 이 버퍼가 **연결과 실행을 가르는 자리**다. 턴은 여기로 발행하고 끝나고, 브라우저는 언제
 * 붙든 [AgentChatEventBuffer.subscribe]로 이어받는다.
 */
class AgentChatEventBufferTest {
    private val metrics = mockk<AgentChatMetrics>(relaxed = true)
    private val instant: Instant = Instant.parse("2026-08-25T00:00:00Z")
    private fun buffer() = AgentChatEventBuffer(Clock.fixed(instant, ZoneOffset.UTC), metrics)

    /** 발행부가 하는 일을 그대로 흉내 낸다 — 번호는 임계 구역 안에서 뽑힌다. */
    private fun AgentChatEventBuffer.publishToken(chatId: String, data: String, seq: Long = 1) =
        publish(chatId, "token", data) { seq }

    @Test
    fun `붙어 있는 구독자 전부에게 같은 것이 간다`() {
        val buffer = buffer()
        val a = buffer.subscribe("c1")
        val b = buffer.subscribe("c1")

        buffer.publishToken("c1", """{"delta":"안"}""")

        assertThat(a.poll(Duration.ZERO)?.data).isEqualTo("""{"delta":"안"}""")
        assertThat(b.poll(Duration.ZERO)?.data).isEqualTo("""{"delta":"안"}""")
    }

    /** 탭을 닫아도 턴이 계속 도는 것이 이 설계의 요점이다. 구독자 0은 오류가 아니다. */
    @Test
    fun `구독자가 없어도 발행이 안 죽는다`() {
        val buffer = buffer()

        buffer.publishToken("c1", "{}")

        assertThat(buffer.subscribe("c1").poll(Duration.ZERO)?.data).isEqualTo("{}")
    }

    @Test
    fun `다른 대화의 이벤트는 안 온다`() {
        val buffer = buffer()
        val subscription = buffer.subscribe("c1")

        buffer.publishToken("c2", "{}")

        assertThat(subscription.poll(Duration.ZERO)).isNull()
    }

    /** 붙는 순간과 발행하는 순간이 갈리면 그 틈의 이벤트를 새 구독자가 통째로 놓친다. */
    @Test
    fun `늦게 붙어도 버퍼에 남은 것을 순서대로 받는다`() {
        val buffer = buffer()
        buffer.publishToken("c1", """{"delta":"안"}""")
        buffer.publishToken("c1", """{"delta":"녕"}""", seq = 2)

        val subscription = buffer.subscribe("c1")

        assertThat(listOf(subscription.poll(Duration.ZERO), subscription.poll(Duration.ZERO)).map { it?.data })
            .containsExactly("""{"delta":"안"}""", """{"delta":"녕"}""")
    }

    @Test
    fun `상한을 넘으면 앞부터 버린다`() {
        val buffer = buffer()
        repeat(AgentChatEventBuffer.MAX_BUFFERED_EVENTS + 1) { buffer.publishToken("c1", "$it") }

        val subscription = buffer.subscribe("c1")

        assertThat(subscription.poll(Duration.ZERO)?.data).isEqualTo("1")
    }

    /** 지우면 그 구독이 조용히 굶는다 — 큐는 살아 있는데 아무도 그 큐에 더 안 넣는다. */
    @Test
    fun `구독자가 붙어 있으면 안 버린다`() {
        val buffer = buffer()
        buffer.publishToken("c1", "{}")
        buffer.subscribe("c1")

        assertThat(buffer.evictIdleAt(instant.plus(Duration.ofMinutes(10)))).isZero()
    }

    @Test
    fun `조용한 대화의 버퍼는 버린다`() {
        val buffer = buffer()
        buffer.publishToken("c1", "{}")

        assertThat(buffer.evictIdleAt(instant.plus(Duration.ofMinutes(10)))).isEqualTo(1)
    }

    /**
     * 「답이 끝나는 순간 새로고침」이 제일 흔한 재접속이라, 보관 시간 안에는 안 버린다.
     * 바로 비우면 매끄러운 재생 대신 히스토리 재조회가 된다.
     */
    @Test
    fun `보관 시간 안이면 조용해도 안 버린다`() {
        val buffer = buffer()
        buffer.publishToken("c1", "{}")

        assertThat(buffer.evictIdleAt(instant.plus(AgentChatEventBuffer.BUFFER_RETENTION.minusSeconds(1)))).isZero()
    }

    @Test
    fun `close 한 구독은 팬아웃 대상에서 빠진다`() {
        val buffer = buffer()
        val subscription = buffer.subscribe("c1")
        subscription.close()

        buffer.publishToken("c1", "{}")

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
        repeat(AgentChatEventBuffer.MAX_BUFFERED_EVENTS) { buffer.publishToken("c1", "$it") }

        val subscription = buffer.subscribe("c1")
        buffer.publishToken("c1", "뒤")

        val received = generateSequence { subscription.poll(Duration.ZERO) }.map { it.data }.toList()
        assertThat(received).hasSize(AgentChatEventBuffer.MAX_BUFFERED_EVENTS + 1).last().isEqualTo("뒤")
    }

    /**
     * **반쯤 굳은 채로 비우면** 그 자리가 곧 재생이 에러 없이 건너뛰는 구멍이 된다 — 다음
     * 플러시는 그 다음 번호부터 넘기고, 읽는 쪽은 「그 사이엔 아무것도 없었다」로 읽는다.
     */
    @Test
    fun `sink 가 던지면 안 비운다`() {
        val buffer = buffer()
        buffer.publishToken("c1", "1", 1)

        assertThatThrownBy { buffer.flushPending("c1") { error("로그가 죽었다") } }
            .hasMessageContaining("로그가 죽었다")

        val flushed = mutableListOf<AgentChatEvent>()
        buffer.flushPending("c1") { flushed += it }
        assertThat(flushed.map { it.seq }).containsExactly(1L)
    }

    @Test
    fun `넘긴 것만 비운다`() {
        val buffer = buffer()
        buffer.publishToken("c1", "1", 1)
        buffer.flushPending("c1") { }
        buffer.publishToken("c1", "2", 2)

        val flushed = mutableListOf<AgentChatEvent>()
        buffer.flushPending("c1") { flushed += it }

        assertThat(flushed.map { it.seq }).containsExactly(2L)
    }

    @Test
    fun `굳힐 것이 없으면 sink 를 아예 안 부른다`() {
        val buffer = buffer()
        buffer.publishToken("c1", "1", 1)
        buffer.flushPending("c1") { }

        var called = false
        buffer.flushPending("c1") { called = true }

        assertThat(called).isFalse()
    }

    @Test
    fun `모르는 대화를 플러시해도 아무 일도 안 난다`() {
        val buffer = buffer()

        var called = false
        buffer.flushPending("없는대화") { called = true }

        assertThat(called).isFalse()
    }

    /**
     * 링과 굳힐 목록은 **버리는 이유가 달라서** 서로를 안 줄인다. 링이 넘쳐 앞을 버렸다고
     * 굳힐 의무가 사라지면 재생에 구멍이 나고 오류가 안 난다.
     */
    @Test
    fun `링이 넘쳐 앞을 버려도 굳힐 것은 안 줄어든다`() {
        val buffer = buffer()
        val count = AgentChatEventBuffer.MAX_BUFFERED_EVENTS + 50
        (1..count).forEach { buffer.publishToken("c1", "$it", it.toLong()) }

        val flushed = mutableListOf<AgentChatEvent>()
        buffer.flushPending("c1") { flushed += it }

        assertThat(flushed.map { it.seq }).containsExactly(*(1L..count.toLong()).toList().toTypedArray())
    }

    /**
     * 발행부가 넷이라 **서로 다른 스레드가 같은 대화에 발행한다.** 굳힐 목록에서 하나라도
     * 새면 재생이 그 번호를 조용히 건너뛴다.
     */
    @Test
    fun `동시에 발행하고 플러시해도 프레임이 안 새어 나간다`() {
        val buffer = buffer()
        val count = 400
        val collected = java.util.concurrent.ConcurrentLinkedQueue<Long>()
        val pool = Executors.newFixedThreadPool(8)
        try {
            val publishers = (1..count).map { seq ->
                pool.submit {
                    buffer.publishToken("c1", "$seq", seq.toLong())
                    buffer.flushPending("c1") { batch -> batch.forEach { collected += it.seq } }
                }
            }
            publishers.forEach { it.get(30, TimeUnit.SECONDS) }
            buffer.flushPending("c1") { batch -> batch.forEach { collected += it.seq } }

            assertThat(collected.toSet()).hasSize(count)
        } finally {
            pool.shutdownNow()
        }
    }
}
