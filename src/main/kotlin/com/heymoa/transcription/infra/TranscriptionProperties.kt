package com.heymoa.transcription.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize
import java.net.URI
import java.time.Duration

@ConfigurationProperties(prefix = "transcription")
data class TranscriptionProperties(
    val readyTimeout: Duration,
    val websocket: WebSocketProperties,
    val elevenlabs: ElevenLabsProperties,
    val audio: AudioProperties,
) {
    data class WebSocketProperties(
        val maxBinaryMessageSize: DataSize,
        val maxTextMessageSize: DataSize,
        val idleTimeout: Duration,
        val sendTimeLimit: Duration,
        val sendBufferSize: DataSize,
    )

    /**
     * 소리를 S3 에 남기는 설정 (APP-416).
     *
     * `bucket` 이 비어 있으면 적재를 아예 안 한다. 로컬 기본값이 그렇다 — 개발 중에 운영
     * 버킷으로 오디오가 새는 것보다 안 남는 쪽이 낫다.
     */
    data class AudioProperties(
        val bucket: String,
        val region: String,
        /**
         * 이 간격마다 버퍼를 민다. 죽으면 최대 이만큼의 **소리**를 잃는다 (전사는 안 잃는다 —
         * 같은 바이트가 업체로도 가고 발화마다 DB 에 들어간다).
         *
         * 상수가 아니라 설정값이다. 실측 전에 굳힐 근거가 없다.
         */
        val flushInterval: Duration,
        /**
         * 세션당 버퍼 상한. S3 가 죽으면 flush 가 계속 실패하면서 버퍼가 무한히 큰다 —
         * 5분이면 세션당 9.6 MB 다. 넘으면 **앞에서부터 버린다.**
         *
         * 소리를 잃는 것은 열화지만 전사가 멈추는 것은 장애다.
         */
        val bufferLimit: DataSize,
        /**
         * 이보다 작은 캡처 점프는 무시한다. 1 샘플 차이로 자르면 오브젝트가 파편화된다.
         */
        val captureJumpThreshold: Duration,
    )

    data class ElevenLabsProperties(
        val apiKey: String,
        val endpoint: URI,
        val connectTimeout: Duration,
        val finalDrainTimeout: Duration,
        val vadSilenceThreshold: Duration,
        val vadThreshold: Double,
    )
}
