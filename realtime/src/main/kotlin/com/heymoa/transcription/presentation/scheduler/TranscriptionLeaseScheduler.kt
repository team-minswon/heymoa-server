package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.TranscriptionLeaseSchedulerConfig.Companion.LEASE_SCHEDULER
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class TranscriptionLeaseScheduler(private val streamHandler: TranscriptionStreamHandler) {
    @Scheduled(fixedDelayString = "PT5S", scheduler = LEASE_SCHEDULER)
    fun run() {
        streamHandler.renewLeases()
    }
}
