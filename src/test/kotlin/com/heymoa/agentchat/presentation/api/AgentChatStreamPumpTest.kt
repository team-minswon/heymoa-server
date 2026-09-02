package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatEventBuffer
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.EVENT_STREAM_RESYNC
import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import com.heymoa.agentchat.infra.AgentChatMetrics
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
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

    /**
     * 검사가 띄운 스레드를 **전부 붙잡아 둔다.** 「안 닫는다」를 보는 검사들은 일부러 pump 를
     * 영영 돌게 두는데, 접지 않으면 그 스레드가 스위트 끝까지 남는다. 실제 `poll` 은 인터럽트에
     * 던지므로 [tearDown] 의 `shutdownNow` 가 그것을 실제로 끝낸다.
     */
    private val workers = mutableListOf<ExecutorService>()

    private fun executor(): ExecutorService = Executors.newSingleThreadExecutor().also { workers += it }

    @AfterEach
    fun tearDown() {
        workers.forEach { it.shutdownNow() }
    }

    private fun runPump(
        chatId: String,
        emitter: SseEmitter,
        replay: List<AgentChatEvent> = emptyList(),
        drainThrough: Long = Long.MIN_VALUE,
        keepOpen: Boolean = true,
    ): CountDownLatch {
        val subscription = buffer.subscribe(chatId)
        val done = CountDownLatch(1)
        executor().execute {
            pump(subscription, emitter, replay, drainThrough, keepOpen)
            done.countDown()
        }
        return done
    }

    @Test
    fun `스트림을 닫는 프레임을 받으면 emitter 를 완료한다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        val done = runPump("c1", emitter)

        buffer.publish("c1", "message_end", """{"messageId":"m1"}""") { 1L }

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        verify(exactly = 1) { emitter.complete() }
    }

    /** `turn_started` 는 이 턴의 첫 프레임이지 마지막이 아니다. */
    @Test
    fun `turn_started 는 스트림을 안 닫는다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        val done = runPump("c1", emitter)

        buffer.publish("c1", "turn_started", """{"turnId":"0K9GVJT2C4Q2A"}""") { 2L }

        assertThat(done.await(1, TimeUnit.SECONDS)).isFalse()
        verify(exactly = 0) { emitter.complete() }
    }

    /**
     * ★ **취소된 턴의 꼬리가 다음 질문의 답에 섞이던 자리.**
     *
     * 「중지」는 턴 행을 `CANCELLED` 로 굳히고 `turn_cancelled` 를 쏘지만, **릴레이는
     * 그것을 곧바로 모른다** — 진전 확인이 `PROGRESS_INTERVAL`(1.5초)마다라 그 사이의
     * 토큰이 계속 버퍼로 나간다. 그것들은 `turn_cancelled`(= 재생 울타리) **뒤**에 쌓이므로
     * 다음 질문의 구독이 붙는 순간 통째로 부어진다.
     *
     * 화면에서는 **2번 질문의 답 자리에 1번 답의 나머지가 먼저 흐르다가**, 2번의
     * `message_end` 가 오면 본문이 통째로 갈리며 제자리를 찾는 것으로 보였다.
     *
     * 새 턴의 `startSeq`(= 이 턴 직전의 마지막 번호)를 `drainThrough` 로 주면 그 아래는
     * 전부 지난 턴의 것이라 버린다.
     */
    @Test
    fun `지난 턴의 늦은 프레임은 새 턴의 스트림에 안 섞인다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        // 1번 턴이 40번까지 쓰고 중지됐다. 새 턴은 그 뒤(41)부터 쓴다.
        val startSeq = 40L
        val done = runPump("c1", emitter, drainThrough = startSeq)

        // 취소를 아직 모르는 릴레이가 1번 턴의 토큰을 계속 민다.
        buffer.publish("c1", "token", """{"delta":"앞 답의 꼬리"}""") { 38L }
        buffer.publish("c1", "token", """{"delta":"도 계속"}""") { 39L }
        // 새 턴의 첫 프레임.
        buffer.publish("c1", "turn_started", """{"turnId":"0K9GVJT2C4Q2A"}""") { 41L }
        buffer.publish("c1", "message_end", """{"messageId":"m2"}""") { 42L }

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        val sent = mutableListOf<SseEmitter.SseEventBuilder>()
        verify { emitter.send(capture(sent)) }
        val frames = sent.map { it.build().joinToString("") { part -> part.data.toString() } }
        assertThat(frames.joinToString("\n"))
            .doesNotContain("앞 답의 꼬리")
            .doesNotContain("도 계속")
            .contains("0K9GVJT2C4Q2A")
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

        buffer.publish("c1", "token", """{"delta":"안"}""") { 3L }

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

    /** 재생이 먼저 나가고, 그 뒤에 실시간이 붙는다. 이음매가 없다. */
    @Test
    fun `재생을 먼저 쏘고 그 뒤에 실시간을 잇는다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        val sent = mutableListOf<SseEmitter.SseEventBuilder>()
        every { emitter.send(capture(sent)) } just Runs
        val replay = listOf(
            AgentChatEvent("c1", 5, "token", """{"delta":"안"}"""),
            AgentChatEvent("c1", 6, "token", """{"delta":"녕"}"""),
        )
        val done = runPump("c1", emitter, replay, drainThrough = 6)

        buffer.publish("c1", "message_end", """{"messageId":"m1"}""") { 7L }

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(sent).hasSize(3)
        assertThat(renderOf(sent[0])).contains("id:5")
        assertThat(renderOf(sent[1])).contains("id:6")
        assertThat(renderOf(sent[2])).contains("id:7")
    }

    /**
     * **재생한 번호를 큐에서 버리는 것이 요점이다.** 구독이 재생보다 먼저 붙으므로 큐에는
     * 브라우저의 낡은 커서부터가 이미 차 있고, 안 버리면 겹치는 만큼 **답의 꼬리가 두 벌**
     * 그려진다.
     */
    @Test
    fun `재생한 번호가 큐에서 또 나오면 버린다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        val sent = mutableListOf<SseEmitter.SseEventBuilder>()
        every { emitter.send(capture(sent)) } just Runs
        val subscription = buffer.subscribe("c1")
        // 큐에 먼저 차 있는 것 — 재생이 이미 덮는 구간이다.
        buffer.publish("c1", "token", """{"delta":"안"}""") { 5L }
        val done = CountDownLatch(1)
        executor().execute {
            pump(subscription, emitter, listOf(AgentChatEvent("c1", 5, "token", """{"delta":"안"}""")), 5)
            done.countDown()
        }

        buffer.publish("c1", "message_end", """{"messageId":"m1"}""") { 6L }

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        // 재생 1 + 종료 1. 큐의 5는 버려졌다.
        assertThat(sent.map { renderOf(it) }.filter { it.contains("id:5") }).hasSize(1)
    }

    /**
     * ★ **닫기 전에 큐에 이미 들어온 꼬리를 비운다.** 릴레이는 턴을 **먼저 굳히고** terminal 을
     * 나중에 쏘므로, 로그를 읽은 직후 상태 조회가 이미 확정을 보는 순간이 있다. 그 틈의
     * 프레임이 큐에 들어오는데 그냥 닫으면 브라우저가 **terminal 없이 EOF** 를 받아 한 번 더
     * 붙어야 한다.
     */
    @Test
    fun `닫기 전에 큐에 남은 꼬리를 비운다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        val sent = mutableListOf<SseEmitter.SseEventBuilder>()
        every { emitter.send(capture(sent)) } just Runs
        val subscription = buffer.subscribe("c1")
        // 상태를 읽은 뒤 릴레이가 쏜 것 — 재생 목록에는 없다.
        buffer.publish("c1", "message_end", """{"messageId":"m1"}""") { 9L }
        val done = CountDownLatch(1)
        executor().execute {
            pump(subscription, emitter, emptyList(), drainThrough = 8, keepOpen = false)
            done.countDown()
        }

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(renderOf(sent.single())).contains("id:9")
        verify(exactly = 1) { emitter.complete() }
    }

    /** **기다리지 않는다.** 기다리면 유휴 대화가 하트비트 주기만큼 열려 있게 된다. */
    @Test
    fun `비울 것이 없으면 곧바로 닫는다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)

        val done = runPump("c1", emitter, keepOpen = false)

        // 하트비트 주기(10초)를 안 기다린다.
        assertThat(done.await(2, TimeUnit.SECONDS)).isTrue()
        verify(exactly = 0) { emitter.send(any<SseEmitter.SseEventBuilder>()) }
    }

    /** 유휴 대화에서 이것이 안 되면 화면의 재연결 타이머가 주기마다 빈 스트림을 다시 연다. */
    @Test
    fun `열어 두지 않기로 했으면 재생만 하고 닫는다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)

        val done = runPump("c1", emitter, keepOpen = false)

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        verify(exactly = 1) { emitter.complete() }
    }

    /** 재생 안에 종료 프레임이 있으면 그 뒤에 올 것이 없다. */
    @Test
    fun `재생에 종료 프레임이 있으면 거기서 닫는다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        val sent = mutableListOf<SseEmitter.SseEventBuilder>()
        every { emitter.send(capture(sent)) } just Runs
        val replay = listOf(
            AgentChatEvent("c1", 5, "message_end", """{"messageId":"m1"}"""),
            AgentChatEvent("c1", 6, "token", "{}"),
        )

        val done = runPump("c1", emitter, replay, drainThrough = 6)

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(sent).hasSize(1)
        verify(exactly = 1) { emitter.complete() }
    }

    /** `stream_resync` 는 스트림을 안 닫는다 — 닫으면 도는 턴의 나머지가 이 연결로 안 온다. */
    @Test
    fun `stream_resync 는 스트림을 안 닫는다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)

        val done = runPump("c1", emitter, listOf(AgentChatEvent("c1", 9, EVENT_STREAM_RESYNC, "{}")), 9)

        assertThat(done.await(1, TimeUnit.SECONDS)).isFalse()
        verify(exactly = 0) { emitter.complete() }
    }

    /** 재생 중에 브라우저가 끊기면 그 자리에서 나간다 — 남은 재생을 헛되이 쏘지 않는다. */
    @Test
    fun `재생 중 전송이 실패하면 바로 나간다`() {
        val emitter = mockk<SseEmitter>()
        every { emitter.send(any<SseEmitter.SseEventBuilder>()) } throws IOException("broken pipe")

        val done = runPump("c1", emitter, listOf(AgentChatEvent("c1", 1, "token", "{}")), 1)

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        verify(exactly = 0) { emitter.complete() }
    }

    /**
     * ★ **유휴 구간에 하트비트가 실제로 나가는가.**
     *
     * `하트비트에는 id 줄이 없다` 는 `frameOf(null)` 을 **직접** 불러 프레임의 **모양**만 본다 —
     * pump 가 그것을 **쏘는지**는 안 본다. `AgentChatTimeoutInvariantsTest` 는 상수끼리 비교라
     * 발행이 사라져도 그대로 초록이다. 실제로 주 루프의 하트비트를 통째로 죽여 봐도
     * **1,353건이 전부 초록이었다.**
     *
     * `origin/dev` 에는 이 행동을 보는 `SseHeartbeatTest` 가 있었고, 하트비트를 pump 안으로
     * 옮기면서 **대체 없이 사라졌다.** 여기가 그 자리를 다시 받는다.
     *
     * **두 가지가 걸린다.** 계약이 20초 이하를 요구하고(넘으면 프록시와 web 유휴 타이머가
     * 정상 스트림을 끊는다), 그리고 **하트비트가 곧 끊김 감지기다** — 아무것도 안 보내면
     * 죽은 연결의 `send` 실패가 영영 안 나서 그 구독이 절대 상한까지 슬롯을 문다.
     */
    @Test
    fun `아무것도 안 흘러도 하트비트가 반복해서 나간다`() {
        val emitter = mockk<SseEmitter>(relaxed = true)
        val subscription = mockk<AgentChatEventBuffer.Subscription>(relaxed = true)
        val beats = CountDownLatch(2)
        // 검증이 도는 동안에도 펌프는 20ms 마다 `send` 를 계속 부른다. 목을 다시 조회하면
        // 그 기록 목록을 순회하는 중에 append 가 끼어들 수 있어, **여기서 프레임을 떠서**
        // 그것만 단언한다.
        val frames = CopyOnWriteArrayList<SseEmitter.SseEventBuilder>()

        // ★ **세는 것과 단언하는 것을 같게 둔다.** `poll` 에서 세면 안 된다 — `send` 는 `poll` 이
        // **리턴한 뒤**에 일어나므로(`AgentChatStreamPump` 의 주 루프), 래치가 0이 되는 순간
        // 보장되는 `send` 는 **한 건뿐**이다. 둘째는 펌프 스레드가 리턴해서 `send` 를 부르기까지의
        // 몇 마이크로초를 검사 스레드보다 먼저 이겨야 나간다. 부하가 없으면 거의 이기고 CI 에서는
        // 진다 — 「가끔 실패」의 정체가 그것이고, 타임아웃을 늘려도 안 고쳐진다(래치는 40ms 에
        // 풀리고 경합은 그 뒤에 벌어진다).
        every { emitter.send(any<SseEmitter.SseEventBuilder>()) } answers {
            frames += firstArg<SseEmitter.SseEventBuilder>()
            beats.countDown()
        }

        // ★ **목도 진짜처럼 기다려야 한다.** 곧바로 null 을 주면 pump 가 빈 루프를 **초당 1.7만
        // 번** 돌고, 그 안의 `emitter.send` 는 relaxed 목이라 호출을 **전부 기록한다** — 남은
        // 스위트가 도는 내내 기록이 쌓여 힙이 얼마든 `Java heap space` 로 죽는다. 실제
        // `poll` 은 `BlockingQueue.poll(timeout)` 이라 기다리고, 인터럽트되면 던진다.
        // 그 던지는 성질이 아래 `shutdownNow` 로 이 스레드를 실제로 끝내는 유일한 길이다 —
        // pump 의 주 루프는 인터럽트 플래그를 보지 않는다.
        every { subscription.poll(any()) } answers {
            Thread.sleep(firstArg<Duration>().toMillis())
            null
        }

        val worker = executor()
        worker.execute { pump(subscription, emitter, heartbeatInterval = Duration.ofMillis(20)) }

        assertThat(beats.await(2, TimeUnit.SECONDS)).isTrue()

        // 사건이 아니라 **주석**이 나간다 — `frameOf(null)` 이 id 줄 없는 keepalive 를 만든다.
        assertThat(frames.take(2)).hasSize(2)
    }
}
