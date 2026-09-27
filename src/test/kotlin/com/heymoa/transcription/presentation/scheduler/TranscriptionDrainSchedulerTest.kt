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

        verify(timeout = 1_000, exactly = 1) { handler.drainAll() }
    }

    // codex astra 드레인 2차 P2. 옮긴 뒤 밀린 행·발화를 쓰는 데는 마감이 없다. 공용 스케줄러 스레드가 거기 묶이면 안 된다
    @Test
    fun `옮기기가 오래 걸려도 스케줄러 스레드를 붙잡지 않는다`() {
        every { metadata.isStopping() } returns true
        every { handler.drainAll() } answers { Thread.sleep(5_000) }

        val startedAt = System.nanoTime()
        scheduler.run()

        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(1))
    }

    @Test
    fun `묻지 못하면 옮기지 않고 다음 주기를 기다린다`() {
        every { metadata.isStopping() } throws AccessDeniedException.builder().message("no ecs:DescribeTasks").build()

        repeat(3) { scheduler.run() }

        verify(exactly = 0) { handler.drainAll() }
    }
}
