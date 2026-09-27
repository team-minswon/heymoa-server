package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import software.amazon.awssdk.services.ecs.model.AccessDeniedException

class TranscriptionDrainSchedulerTest {
    private val metadata = mockk<EcsTaskMetadataClient>()
    private val handler = mockk<TranscriptionStreamHandler>(relaxed = true)
    private val scheduler = TranscriptionDrainScheduler(metadata, handler)

    @Test
    fun `제어면이 멈추기로 했으면 옮긴다`() {
        every { metadata.isStopping() } returns true

        scheduler.run()

        verify(exactly = 1) { handler.drainAll() }
    }

    @Test
    fun `묻지 못하면 옮기지 않고 다음 주기를 기다린다`() {
        every { metadata.isStopping() } throws AccessDeniedException.builder().message("no ecs:DescribeTasks").build()

        repeat(3) { scheduler.run() }

        verify(exactly = 0) { handler.drainAll() }
    }
}
