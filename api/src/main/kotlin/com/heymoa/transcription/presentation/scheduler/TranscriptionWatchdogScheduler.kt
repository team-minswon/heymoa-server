package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.CloseStaleTranscriptionSessionsService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class TranscriptionWatchdogScheduler(
    private val closeStaleTranscriptionSessionsService: CloseStaleTranscriptionSessionsService,
) {
    @Scheduled(fixedDelayString = "\${transcription.watchdog.interval}")
    fun run() {
        closeStaleTranscriptionSessionsService()
    }
}
