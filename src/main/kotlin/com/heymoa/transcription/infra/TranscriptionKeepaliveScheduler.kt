package com.heymoa.transcription.infra

import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.TranscriptionKeepaliveSchedulerConfig.Companion.KEEPALIVE_SCHEDULER
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 소리가 안 가는 세션의 업체 연결을 붙잡는 주기 작업 (APP-479).
 *
 * **주기와 임계가 다른 값이다.** 「얼마나 자주 볼까」와 「얼마나 쉬면 보낼까」는 다른 질문인데
 * 한 값이 둘을 맡고 있었고, 그러면 최악의 간격이 주기의 두 배가 되어 업체 상한까지의 여유가
 * 절반이 된다. 갈라 두면 임계는 그대로 둔 채 최악 간격만 줄어든다 — **업체 쪽 동작은 안
 * 바뀐다.** 값은 [TranscriptionProperties.KeepaliveProperties] 가 소유한다.
 *
 * **전용 풀에서 돈다** ([TranscriptionKeepaliveSchedulerConfig]). 늦으면 업체가 연결을 닫으므로
 * 조립 같은 긴 작업 뒤에 설 수 없다.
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
