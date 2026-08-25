package com.heymoa.transcription.infra

import com.heymoa.transcription.application.TranscriptionStreamHandler
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 소리가 안 가는 세션의 업체 연결을 붙잡는 주기 작업 (APP-479).
 *
 * **주기와 임계가 같은 값이라 최악의 간격은 두 배**다. 업체 상한이 20초이므로 8초면
 * 최악 16초로 그 안에 들어간다.
 */
@Component
@ConditionalOnProperty(
    prefix = "transcription.soniox.keepalive",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class TranscriptionKeepaliveScheduler(private val streamHandler: TranscriptionStreamHandler) {
    @Scheduled(fixedDelayString = "\${transcription.soniox.keepalive.idle-after:PT8S}")
    fun run() {
        streamHandler.sendKeepalives()
    }
}
