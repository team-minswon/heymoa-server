package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.TranscriptionKeepaliveSchedulerConfig.Companion.KEEPALIVE_SCHEDULER
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 소리가 안 가는 세션의 업체 연결을 붙잡는 주기 작업 (APP-479).
 *
 * 전용 풀에서 돈다 — 이유는 [com.heymoa.transcription.infra.TranscriptionKeepaliveSchedulerConfig].
 * 주기와 임계는 [com.heymoa.transcription.infra.TranscriptionProperties.KeepaliveProperties] 가 소유한다.
 */
@Component
@ConditionalOnProperty(
    prefix = "transcription.soniox.keepalive",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class TranscriptionKeepaliveScheduler(private val streamHandler: TranscriptionStreamHandler) {
    @Scheduled(
        fixedDelayString = "\${transcription.soniox.keepalive.interval:PT3S}",
        scheduler = KEEPALIVE_SCHEDULER,
    )
    fun run() {
        streamHandler.sendKeepalives()
    }
}
