package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import software.amazon.awssdk.services.ecs.model.AccessDeniedException
import java.time.Duration

class TranscriptionDrainSchedulerTest {
    private val metadata = mockk<EcsTaskMetadataClient>()
    private val handler = mockk<TranscriptionStreamHandler>(relaxed = true)
    private val scheduler = TranscriptionDrainScheduler(metadata, handler)

    @Test
    fun `제어면이 멈추기로 했으면 옮긴다`() {
        every { metadata.isStopping() } returns true

        scheduler.run()

        verify(timeout = 1_000, exactly = 1) { handler.drainAll(any()) }
    }

    // APP-728 두 스트림 겹치기는 옛 스트림을 최대 16초 더 살린다. SIGTERM 으로만 알면 stopTimeout(30초) 안에 끝나야 SIGKILL 을 피한다.
    // 제어면은 ALB 가 소켓을 끊기 약 55초 전에 알려 준다
    @Test
    fun `컨텍스트 종료로 알면 stopTimeout 안에, 제어면으로 알면 그보다 길게 옮기게 한다`() {
        every { metadata.isStopping() } returns true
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
        every { handler.drainAll(any()) } answers { Thread.sleep(5_000) }

        val startedAt = System.nanoTime()
        scheduler.run()

        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(1))
    }

    @Test
    fun `묻지 못하면 옮기지 않고 다음 주기를 기다린다`() {
        every { metadata.isStopping() } throws AccessDeniedException.builder().message("no ecs:DescribeTasks").build()

        repeat(3) { scheduler.run() }

        verify(exactly = 0) { handler.drainAll(any()) }
    }
}
