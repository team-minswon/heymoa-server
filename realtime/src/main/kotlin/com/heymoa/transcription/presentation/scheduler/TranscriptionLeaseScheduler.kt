package com.heymoa.transcription.presentation.scheduler

import com.heymoa.shared.infra.TRANSCRIPTION_LEASE_SCHEDULER
import com.heymoa.transcription.application.TranscriptionStreamHandler
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class TranscriptionLeaseScheduler(private val streamHandler: TranscriptionStreamHandler) {
    @Scheduled(fixedDelayString = "PT5S", scheduler = TRANSCRIPTION_LEASE_SCHEDULER)
    fun run() {
        streamHandler.renewLeases()
    }
}
