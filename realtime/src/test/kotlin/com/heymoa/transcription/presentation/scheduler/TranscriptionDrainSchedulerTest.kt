package com.heymoa.transcription.presentation.scheduler

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.shared.application.event.LoadBalancerDrainingEvent
import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import software.amazon.awssdk.services.ecs.model.AccessDeniedException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference

class TranscriptionDrainSchedulerTest {
    private val metadata = mockk<EcsTaskMetadataClient>()
    private val handler = mockk<TranscriptionStreamHandler>(relaxed = true)
    private val clock = MovableClock()
    private val events = mockk<ApplicationEventPublisher>(relaxed = true)
    private val scheduler = TranscriptionDrainScheduler(metadata, handler, clock, events)

    private val logger = LoggerFactory.getLogger(TranscriptionDrainScheduler::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>().apply { start() }.also { logger.addAppender(it) }

    @AfterEach
    fun detach() {
        logger.detachAppender(appender)
    }

    @Test
    fun `제어면이 멈추기로 했고 ALB 가 나를 뺐으면 옮긴다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } returns true

        scheduler.run()

        verify(timeout = 1_000, exactly = 1) { handler.drainAll(any()) }
    }

    // 폴백으로 떨어져도 녹음은 이어진다. 어느 길로 열렸는지가 줄에 없으면 권한이 빠져 매번 폴백이어도 모른다
    @Test
    fun `드레인을 연 길을 한 번만 남기고 제어면 길이 열린 뒤의 종료 신호는 다시 남기지 않는다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } returns true

        scheduler.run()
        scheduler.run()
        scheduler.onShutdown()

        assertThat(appender.list.map { it.formattedMessage }.filter { it.startsWith("전사 드레인 시작") })
            .containsExactly("전사 드레인 시작: trigger=control_plane, noticeMs=55000")
    }

    @Test
    fun `제어면 신호 없이 종료 신호에서 처음 옮기면 shutdown 으로 남긴다`() {
        scheduler.onShutdown()

        assertThat(appender.list.map { it.formattedMessage }.filter { it.startsWith("전사 드레인 시작") })
            .containsExactly("전사 드레인 시작: trigger=shutdown, noticeMs=25000")
    }

    @Test
    fun `ALB 조회가 실패해 확인 없이 옮기면 alb_unknown 으로 남긴다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } throws IllegalStateException("권한 없음")

        scheduler.run()

        assertThat(appender.list.map { it.formattedMessage }.filter { it.startsWith("전사 드레인 시작") })
            .containsExactly("전사 드레인 시작: trigger=alb_unknown, noticeMs=55000")
    }

    // APP-738 제어면은 ALB 가 대상을 빼기 11~32초 전에 STOPPED 가 된다. 그 사이 옮기면 ALB 가 새 소켓을 아직 옛 태스크로 보낸다
    @Test
    fun `제어면이 멈추기로 했어도 ALB 가 아직 나를 보내는 동안은 옮기지 않는다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } returns false

        repeat(3) {
            scheduler.run()
            clock.advance(Duration.ofSeconds(5))
        }

        verify(exactly = 0) { handler.drainAll(any()) }
    }

    @Test
    fun `ALB 가 빼는 것을 끝내 못 보면 제어면이 멈추기로 한 뒤 시한이 지나 옮긴다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } returns false

        scheduler.run()
        clock.advance(Duration.ofSeconds(39))
        scheduler.run()
        verify(exactly = 0) { handler.drainAll(any()) }

        clock.advance(Duration.ofSeconds(1))
        scheduler.run()
        verify(timeout = 1_000, exactly = 1) { handler.drainAll(any()) }
    }

    // 권한(elasticloadbalancing:DescribeTargetHealth)이 없이 배포돼도 지금처럼 옮긴다. 확인 때문에 못 옮기는 일은 없게
    @Test
    fun `ALB 를 못 물으면 곧바로 옮기고 경고는 한 번만 남긴다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } throws
            IllegalStateException("no elasticloadbalancing:DescribeTargetHealth")

        repeat(3) { scheduler.run() }

        verify(timeout = 1_000, atLeast = 1) { handler.drainAll(any()) }
        assertThat(appender.list.filter { it.level == Level.WARN }).hasSize(1)
    }

    // APP-750 노트 토픽·채팅 SSE 를 먼저 흩어 닫는 것은 draining 을 실제로 봤을 때만이다. 한 번만 알린다
    @Test
    fun `ALB 가 나를 뺀 것을 보면 먼저 닫으라고 한 번만 알린다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } returns true

        repeat(3) { scheduler.run() }

        verify(exactly = 1) { events.publishEvent(LoadBalancerDrainingEvent) }
    }

    // 못 물었는데 닫으면 다시 붙는 연결이 아직 이 태스크로 와서 튕긴다. 녹음은 옮기되 노트 토픽·채팅은 ALB 에 맡긴다
    @Test
    fun `ALB 를 못 물었거나 시한이 지나 옮길 때는 먼저 닫으라고 알리지 않는다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } throws IllegalStateException("no permission")
        scheduler.run()
        every { metadata.isOutOfLoadBalancer() } returns false
        clock.advance(Duration.ofSeconds(40))
        scheduler.run()

        verify(timeout = 1_000, atLeast = 2) { handler.drainAll(any()) }
        verify(exactly = 0) { events.publishEvent(any<Any>()) }
    }

    @Test
    fun `제어면이 멈추기로 하지 않았으면 ALB 는 묻지 않는다`() {
        every { metadata.isStopping() } returns false

        scheduler.run()

        verify(exactly = 0) { metadata.isOutOfLoadBalancer() }
        verify(exactly = 0) { handler.drainAll(any()) }
    }

    // APP-728 두 스트림 겹치기는 옛 스트림을 최대 16초 더 살린다. SIGTERM 으로만 알면 stopTimeout(30초) 안에 끝나야 SIGKILL 을 피한다.
    // ALB 가 나를 뺀 것을 보면 소켓을 끊기 약 55초 전이다
    @Test
    fun `컨텍스트 종료로 알면 stopTimeout 안에, 제어면으로 알면 그보다 길게 옮기게 한다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } returns true
        val withins = mutableListOf<Duration>()
        every { handler.drainAll(capture(withins)) } returns Unit

        scheduler.onShutdown()
        scheduler.run()

        verify(timeout = 1_000, exactly = 2) { handler.drainAll(any()) }
        assertThat(withins[0]).isLessThan(Duration.ofSeconds(30))
        assertThat(withins[1]).isGreaterThan(withins[0])
    }

    // codex astra 드레인 2차 P2. 옮긴 뒤 밀린 행·발화를 쓰는 데는 마감이 없다. 공용 스케줄러 스레드가 거기 묶이면 안 된다
    @Test
    fun `옮기기가 오래 걸려도 스케줄러 스레드를 붙잡지 않는다`() {
        every { metadata.isStopping() } returns true
        every { metadata.isOutOfLoadBalancer() } returns true
        val mover = AtomicReference<Thread>()
        every { handler.drainAll(any()) } answers { mover.set(Thread.currentThread()) }

        scheduler.run()

        verify(timeout = 1_000) { handler.drainAll(any()) }
        assertThat(mover.get()).isNotSameAs(Thread.currentThread())
    }

    @Test
    fun `제어면을 묻지 못하면 옮기지 않고 다음 주기를 기다린다`() {
        every { metadata.isStopping() } throws AccessDeniedException.builder().message("no ecs:DescribeTasks").build()

        repeat(3) { scheduler.run() }

        verify(exactly = 0) { handler.drainAll(any()) }
    }

    private class MovableClock : Clock() {
        private var now = Instant.parse("2026-09-28T08:00:00Z")

        fun advance(by: Duration) {
            now = now.plus(by)
        }

        override fun instant(): Instant = now

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }
}
