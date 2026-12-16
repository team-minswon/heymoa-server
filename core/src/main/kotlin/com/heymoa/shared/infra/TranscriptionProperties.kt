package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize
import java.net.URI
import java.time.Duration

@ConfigurationProperties(prefix = "transcription")
data class TranscriptionProperties(
    val readyTimeout: Duration,
    val websocket: WebSocketProperties,
    val soniox: SonioxProperties,
    val watchdog: WatchdogProperties,
    val audio: AudioProperties,
    val lease: LeaseProperties = LeaseProperties(),
    val lateUtteranceGrace: Duration = Duration.ofSeconds(10),
    val utterance: UtteranceProperties = UtteranceProperties(),
) {
    /** 업체는 쉬지 않고 말하면 발화 끝(`<end>`)을 안 줘서, 확정이 [maxLength] 를 넘으면 서버가 가장 긴 쉼에서 앞부분을 한 행으로 저장합니다. */
    data class UtteranceProperties(val maxLength: Duration = Duration.ofSeconds(25)) {
        init {
            require(maxLength.isZero || maxLength >= Duration.ofSeconds(5)) {
                "utterance.max-length 는 0(끔) 이거나 5초 이상이어야 합니다: $maxLength"
            }
        }
    }

    data class WebSocketProperties(
        val maxBinaryMessageSize: DataSize,
        val maxTextMessageSize: DataSize,
        val idleTimeout: Duration,
        val sendTimeLimit: Duration,
        val sendBufferSize: DataSize,
    )

    data class AudioProperties(
        val bucket: String,
        val region: String,
        val flushInterval: Duration,
        val flushBytes: DataSize,
        val bufferLimit: DataSize,
        val reconcileBeforeAttach: Duration = Duration.ofSeconds(2),
    )

    data class WatchdogProperties(val interval: Duration, val abandonAfter: Duration)

    data class LeaseProperties(val audioIdleAfter: Duration = Duration.ofSeconds(5))

    data class SonioxProperties(
        val apiKey: String,
        val endpoint: URI,
        val model: String,
        val connectTimeout: Duration,
        val finalDrainTimeout: Duration,
        val endpointDetection: EndpointDetectionProperties,
        val keepalive: KeepaliveProperties,
        val sendTimeout: Duration = Duration.ofSeconds(2),
        val responseTimeout: Duration = Duration.ofSeconds(15),
        val languageHints: List<String> = listOf("ko"),
        val languageHintsStrict: Boolean? = null,
        val enableLanguageIdentification: Boolean = true,
        /** 토큰의 `speaker` 는 쓰지 않습니다. 켜는 이유는 쉼 없는 발화의 단어 확정이 빨라져서입니다. */
        val enableSpeakerDiarization: Boolean = true,
        val context: ContextProperties = ContextProperties(),
    ) {
        // 업체가 세션마다 거절해 회의가 시작돼서야 드러나므로 기동에서 막습니다
        init {
            require(
                "-v5" in model ||
                    "-v6" in model ||
                    (endpointDetection.latencyAdjustmentLevel == null && endpointDetection.sensitivity == null),
            ) { "endpoint latency-adjustment-level·sensitivity 는 v5·v6 모델 전용입니다: model=$model" }
        }
    }

    /** 인식 정확도를 올리는 힌트입니다. 비면 `context` 를 안 보냅니다. 업체 상한은 8000 토큰입니다. */
    data class ContextProperties(
        val text: String? = null,
        val terms: List<String> = emptyList(),
        val meetingEnabled: Boolean = false,
        /** 업체에 보내는 맥락 전체의 글자 합계 상한입니다. 넘으면 업체가 연결 시작을 거절합니다(한국어는 글자 하나가 1~2 토큰). */
        val maxChars: Int = 4_000,
    ) {
        init {
            require(maxChars > 0) { "soniox.context.max-chars 는 양수여야 합니다: maxChars=$maxChars" }
        }
    }

    /**
     * 업체는 오디오도 keepalive 도 20초 넘게 안 오면 연결을 닫고 스트림 전체 길이로 과금합니다. [idleAfter] + 1초가 20초 안이어야 하고 [maxIdle] 뒤에는 그만 보냅니다.
     */
    data class KeepaliveProperties(val idleAfter: Duration, val maxIdle: Duration)

    /**
     * 업체는 침묵이 아니라 의미로 끊습니다. [maxDelay] 는 발화 길이 상한이 아니라 말이 멈춘 뒤 기다리는
     * 상한입니다(https://soniox.com/docs/stt/rt/endpoint-detection).
     */
    data class EndpointDetectionProperties(
        /** `0`~`3`, v5·v6 전용. null 이면 업체 기본(0)입니다. */
        val latencyAdjustmentLevel: Int?,
        /** `-1.0`~`1.0`, v5·v6 전용. */
        val sensitivity: Double?,
        /** `500ms`~`3s`. null 이면 업체 기본(2s)입니다. */
        val maxDelay: Duration?,
        val enabled: Boolean = true,
    ) {
        // 범위를 벗어나면 업체가 세션마다 거절하므로 기동에서 막습니다
        init {
            require(latencyAdjustmentLevel == null || latencyAdjustmentLevel in 0..3) {
                "latencyAdjustmentLevel 은 0~3 이어야 합니다: $latencyAdjustmentLevel"
            }
            require(sensitivity == null || sensitivity in -1.0..1.0) { "sensitivity 는 -1.0~1.0 이어야 합니다: $sensitivity" }
            require(maxDelay == null || maxDelay.toMillis() in 500..3_000) { "maxDelay 는 500ms~3s 여야 합니다: $maxDelay" }
        }
    }
}
