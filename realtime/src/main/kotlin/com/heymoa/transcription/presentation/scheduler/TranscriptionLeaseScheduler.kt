package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.TranscriptionLeaseSchedulerConfig.Companion.LEASE_SCHEDULER
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 이 인스턴스의 전사 부착이 리스를 민다. 5초마다 now+15s 라 세 번 놓쳐야 식는다.
 * 전용 풀에서 돈다 — 이유는 [com.heymoa.transcription.infra.TranscriptionLeaseSchedulerConfig].
 */
@Component
class TranscriptionLeaseScheduler(private val streamHandler: TranscriptionStreamHandler) {
    @Scheduled(fixedDelayString = "PT5S", scheduler = LEASE_SCHEDULER)
    fun run() {
        streamHandler.renewLeases()
    }
}
