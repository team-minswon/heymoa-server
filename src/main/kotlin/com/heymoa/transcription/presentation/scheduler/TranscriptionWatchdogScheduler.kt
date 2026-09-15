package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.CloseStaleTranscriptionSessionsService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 끊긴 전사 세션 정리 유스케이스를 주기 실행하는 어댑터. */
@Component
@ConditionalOnProperty(
    prefix = "transcription.watchdog",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class TranscriptionWatchdogScheduler(
    private val closeStaleTranscriptionSessionsService: CloseStaleTranscriptionSessionsService,
) {
    @Scheduled(fixedDelayString = "\${transcription.watchdog.interval:PT1M}")
    fun run() {
        closeStaleTranscriptionSessionsService()
    }
}
