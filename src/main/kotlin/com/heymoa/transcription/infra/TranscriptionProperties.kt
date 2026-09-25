package com.heymoa.transcription.infra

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

    /**
     * 조각이 끊긴 세션을 닫는 주기 작업 (APP-417).
     *
     * [staleAfter] 는 **브라우저 재연결 시간보다 넉넉하면 안 된다** — 브라우저가 다시 열려면
     * 옛 세션이 먼저 걷혀야 하기 때문이다 (APP-535). 예전 주석이 그 반대로 적혀 있었는데,
     * 재연결이 없던 시절엔 「길수록 안전」이 맞았다. 지금은 길수록 노트가 잠겨 있는다.
     *
     * 하한은 살아 있는 세션에서도 `last_chunk_at` 이 뒤처지는 폭이다 — 눌러 쓰기 15s
     * (`TranscriptionStreamHandler.TOUCH_INTERVAL_NANOS`) + 업체 재연결 중 frame 을 버리는
     * 구간 최대 [SonioxProperties.connectTimeout].
     */
    data class WatchdogProperties(val interval: Duration, val staleAfter: Duration)

    /**
     * 받아쓰기 업체 (APP-417).
     *
     * `sampleRate`·`channelCount` 가 여기 없다 — **세션 열에서 읽는다.** 기기가 계약값을 못 열 수
     * 있고, 나중에 계약을 바꿔도 옛 세션의 좌표가 안 밀려야 한다.
     */
    data class SonioxProperties(
        val apiKey: String,
        val endpoint: URI,
        val model: String,
        val connectTimeout: Duration,
        /** `finalize` 뒤 `<fin>` 을 기다리는 상한. 넘으면 세션을 실패로 끝낸다. */
        val finalDrainTimeout: Duration,
        val endpointDetection: EndpointDetectionProperties,
        val keepalive: KeepaliveProperties,
        val languageHints: List<String> = listOf("ko", "en"),
        val languageHintsStrict: Boolean? = null,
        val enableLanguageIdentification: Boolean = true,
        /** 켜도 토큰의 `speaker` 를 읽지 않는다. 화자는 PRO-32 가 회의 뒤에 채운다 — 실험용이다. */
        val enableSpeakerDiarization: Boolean = false,
        val maxNonFinalTokensDurationMs: Int? = null,
        val context: ContextProperties = ContextProperties(),
    ) {
        // 업체가 세션마다 거절하므로 회의가 시작돼서야 드러난다. 기동에서 막는다
        init {
            require(
                "-v5" in model ||
                    (endpointDetection.latencyAdjustmentLevel == null && endpointDetection.sensitivity == null),
            ) { "endpoint latency-adjustment-level·sensitivity 는 v5 모델 전용입니다: model=$model" }
        }
    }

    /** 인식 정확도를 올리는 힌트. 비면 `context` 를 안 보낸다. 업체 상한은 8000 토큰이다. */
    data class ContextProperties(val text: String? = null, val terms: List<String> = emptyList())

    /**
     * 소리가 안 갈 때 업체 연결을 붙잡는 설정 (APP-479).
     *
     * 업체는 오디오도 keepalive 도 **20초** 넘게 안 오면 연결을 닫는다. 브라우저 망이 끊기면
     * 우리 쪽은 멀쩡한데 보낼 소리만 없어지므로, 그때 이것이 없으면 세션이 죽는다.
     *
     * https://soniox.com/docs/stt/rt/connection-keepalive
     */
    data class KeepaliveProperties(
        /**
         * **얼마나 자주 볼까.** 이 값이 [idleAfter] 와 달라야 한다 -- 같으면 임계를 막 넘긴
         * 세션이 한 주기를 더 기다려 최악의 간격이 두 배가 된다.
         *
         * 최악의 간격은 `idleAfter + interval` 이고 그것이 업체 상한 안에 들어가야 한다.
         * 보내는 것이 21바이트라 짧게 잡는 비용이 사실상 없다.
         */
        val interval: Duration,
        /**
         * **이만큼 소리가 안 오면 보낸다.** 업체 쪽 동작을 정하는 값이라 [interval] 을 줄여도
         * 이건 그대로다 -- 여전히 이만큼 쉰 세션에만 나간다.
         */
        val idleAfter: Duration,
        /**
         * 이만큼 지나도 소리가 안 오면 **그만 보낸다.**
         *
         * 업체는 **스트림 전체 길이로 과금한다** — 처리한 오디오 기준이 아니다. 끊긴 회의를
         * 영영 붙잡고 있으면 그만큼 돈이 나간다. 워치독이 죽은 세션을 닫는 기준과 맞춘다.
         */
        val maxIdle: Duration,
    )

    /**
     * 발화를 어디서 끊을지 (PRO-31).
     *
     * 업체는 **침묵이 아니라 의미로 끊는다** — 쉬지 않고 말하면 끊을 이유를 못 찾아서 발화가
     * 끝없이 길어진다. 실측에서 131초·2,045자짜리 한 발화가 나왔다.
     *
     * **[maxDelay] 는 발화 길이 상한이 아니다.** 「말이 멈춘 뒤」 기다리는 상한이라 쉬지 않고
     * 말하는 동안에는 관여하지 않는다. 길이를 보장하려면 `finalize` 를 직접 보내야 한다.
     *
     * https://soniox.com/docs/stt/rt/endpoint-detection
     */
    data class EndpointDetectionProperties(
        /**
         * `0`~`3`, v5 전용. 올릴수록 빨리·자주 끊는다. 대가는 정확도다 — 모델이 고쳐 쓸 시간이 준다.
         * null 이면 안 보내 업체 기본(0)을 따른다.
         */
        val latencyAdjustmentLevel: Int?,
        /** `-1.0`~`1.0`, v5 전용. 올릴수록 끊을 확률이 오른다. */
        val sensitivity: Double?,
        /** `500ms`~`3s`. 말이 **멈춘 뒤** 기다리는 상한. null 이면 업체 기본(2s). */
        val maxDelay: Duration?,
        /** 끄면 `<end>` 가 안 와서 발화가 `finalize` 전까지 안 끊긴다. 실험용이다. */
        val enabled: Boolean = true,
    ) {
        // 범위를 벗어나면 업체가 세션마다 거절한다. 사람이 손으로 고치는 값이라 기동에서 막는다
        init {
            require(latencyAdjustmentLevel == null || latencyAdjustmentLevel in 0..3) {
                "latencyAdjustmentLevel 은 0~3 이어야 합니다: $latencyAdjustmentLevel"
            }
            require(sensitivity == null || sensitivity in -1.0..1.0) { "sensitivity 는 -1.0~1.0 이어야 합니다: $sensitivity" }
            require(maxDelay == null || maxDelay.toMillis() in 500..3_000) { "maxDelay 는 500ms~3s 여야 합니다: $maxDelay" }
        }
    }
}
