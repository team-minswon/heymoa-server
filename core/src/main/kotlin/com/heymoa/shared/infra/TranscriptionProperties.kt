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
    /**
     * 같은 탭의 새 시작이 옛 세션을 닫은 뒤에도 그 세션의 발화를 받는 창. 옛 부착은 다른 서버에서 업체 마무리(3초)를
     * 하는 중일 수 있다. 회의가 끝났으면 창 안이어도 안 받는다.
     */
    val lateUtteranceGrace: Duration = Duration.ofSeconds(10),
    val utterance: UtteranceProperties = UtteranceProperties(),
) {
    /**
     * 발화 하나의 길이를 서버가 막는 설정.
     *
     * 업체는 쉬지 않고 말하면 발화 끝(`<end>`)을 안 주고, 그동안 확정 토큰은 메모리에만 쌓인다. 길이가 [maxLength] 를 넘으면
     * 서버가 쉼이 가장 긴 자리(문장부호가 있으면 그 뒤)에서 앞부분을 한 행으로 저장하고 뒤는 이어서 쌓는다.
     * 업체 설정은 건드리지 않는다.
     */
    data class UtteranceProperties(
        /**
         * 확정이 이만큼 쌓이면 쪼갠다. `0` 이면 끈다. 평범한 발화는 대개 이보다 짧아야 정상 발화가 안 갈린다 — 끝점 지연 1초에서
         * 평범한 구간의 발화 p99 가 약 21초였다. 너무 작으면 문장 한가운데서 갈리므로 5초 아래는 기동에서 막는다.
         */
        val maxLength: Duration = Duration.ofSeconds(25),
    ) {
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

    /**
     * 소리를 S3 에 남기는 설정. `bucket` 이 비어 있으면 적재를 아예 안 한다(`S3AudioObjectStore`).
     */
    data class AudioProperties(
        val bucket: String,
        val region: String,
        /**
         * 이 간격마다 버퍼를 S3 에 올린다. ACK 가 이만큼 늦고, 서버가 죽으면 브라우저가 이만큼을 다시 보낸다.
         * 5초면 시간당 PUT 720개다.
         */
        val flushInterval: Duration,
        /** 간격 전이라도 이만큼 모이면 올린다. 오브젝트 하나가 너무 커지지 않게 한다. */
        val flushBytes: DataSize,
        /**
         * 부착 하나가 아직 못 올린 오브젝트의 상한. S3 가 죽으면 여기에 쌓인다. 넘으면 들어온 오브젝트를 버리고 WARN 을
         * 남긴 뒤 브라우저를 다시 붙게 한다 — ACK 가 버린 구간을 안 건너므로 브라우저가 들고 있다가 다시 보낸다.
         * 브라우저 버퍼(10MiB)와 같게 둔다.
         */
        val bufferLimit: DataSize,
        /**
         * 부착 전에 S3 목록과 행을 맞추는 상한. 넘으면 행만으로 붙고 맞추기는 뒤에서 마친다. 행은 S3 에 있는 것만
         * 적으므로 그 durable 은 실제보다 작을 수만 있다 — 브라우저가 더 보낼 뿐이다.
         */
        val reconcileBeforeAttach: Duration = Duration.ofSeconds(2),
    )

    /**
     * 부착 없이 버려진 세션을 닫는 주기 작업.
     *
     * [abandonAfter] 는 리스가 끝난 뒤 같은 세션으로 돌아올 수 있는 창이다. 브라우저는 끊김을 알아챈 뒤
     * 30초에 포기하고, server 는 조용한 끊김이면 끊긴 뒤 36~43초에야 안다. 60초면 브라우저의 마지막 시도보다 늦게
     * 닫는다. 더 길면 다른 참가자의 새 녹음이 그만큼 409 로 막힌다.
     */
    data class WatchdogProperties(val interval: Duration, val abandonAfter: Duration)

    /**
     * 부착이 리스를 미는 조건.
     *
     * 조각이 [audioIdleAfter] 넘게 안 오면 부착이 남아 있어도 안 민다. 망이 먹통이면 소켓은 STOMP 하트비트로 끊길
     * 때까지 1분 가까이 남고, 그동안 민 리스가 남의 회의 종료를 막는다. 조각은 무음에도 약 100ms 마다 온다.
     */
    data class LeaseProperties(val audioIdleAfter: Duration = Duration.ofSeconds(5))

    /**
     * 받아쓰기 업체. `sampleRate`·`channelCount` 는 여기 없고 세션 열에서 읽는다(`SonioxRealtimeMessageCodec`).
     */
    data class SonioxProperties(
        val apiKey: String,
        val endpoint: URI,
        val model: String,
        val connectTimeout: Duration,
        /** stop 뒤 업체의 `finished` 를 기다리는 상한. 넘어도 세션은 완료한다 — 그 뒤 발화만 못 받는다. */
        val finalDrainTimeout: Duration,
        val endpointDetection: EndpointDetectionProperties,
        val keepalive: KeepaliveProperties,
        /**
         * 프레임 하나를 소켓에 넘기는 상한. 넘으면 연결이 죽은 것으로 보고 재연결한다.
         *
         * 정상이면 1ms 도 안 걸린다 — 커널 송신 버퍼에 3.2 KB 를 넣는 일이다. 이것이 막혔다는
         * 것은 업체가 몇 초치 오디오를 이미 안 읽었다는 뜻이다. 전사 갈래의 스레드만 막히고 정본은
         * 안 막히지만, 그동안 글자가 멈추므로 [connectTimeout] 보다 짧게 둔다.
         */
        val sendTimeout: Duration = Duration.ofSeconds(2),
        /**
         * 오디오를 이만큼 보냈는데 업체가 아무것도 안 보냈으면 죽은 것으로 보고 재연결한다.
         * 벽시계가 아니라 보낸 오디오 길이로 잰다 — 브라우저가 끊겨 소리가 안 가는 동안은 안 센다.
         *
         * 말하는 동안의 응답 간격은 수백 ms 다. 조용한 구간에 업체가 무엇을 보내는지는 모른다.
         * 아무것도 안 보낸다면 긴 침묵마다 헛재연결이 난다. 진짜 업체로 재기 전까지 넉넉히 둔다.
         */
        val responseTimeout: Duration = Duration.ofSeconds(15),
        val languageHints: List<String> = listOf("ko", "en"),
        val languageHintsStrict: Boolean? = null,
        val enableLanguageIdentification: Boolean = true,
        /**
         * 토큰의 `speaker` 는 쓰지 않고 발화 행 `tokens` 에 원문으로만 남긴다(`TranscriptToken.extra`).
         * 화자는 회의 뒤 화자 분리가 채운다. 켜는 이유는 확정 속도다 — 쉼 없는 발화에서 단어 확정이 p50 5.8초 → 2.1초로 당겨진다.
         */
        val enableSpeakerDiarization: Boolean = true,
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

    /**
     * 인식 정확도를 올리는 힌트. 비면 `context` 를 안 보낸다. 업체 상한은 8000 토큰이다.
     *
     * [meetingEnabled] 는 **회의가 아는 값(프로젝트 이름·회의 제목·참석자 이름·안건·용어)을 업체에 보낼지**다. 보내는 항목이 음성
     * 밖으로 늘어나므로(참석자 이름은 개인정보) 개인정보 처리방침의 전송 항목 안내가 먼저 맞춰진 뒤에 켠다. 기본은 끔이다.
     */
    data class ContextProperties(
        val text: String? = null,
        val terms: List<String> = emptyList(),
        val meetingEnabled: Boolean = false,
        /**
         * 업체에 보내는 맥락 전체(general·text·terms, 전역 힌트 포함)의 글자 합계 상한. 넘으면 업체가 연결 시작을 거절한다.
         * 8,000 토큰의 절반으로 잡았다 — 한국어는 글자 하나가 1~2 토큰이다.
         */
        val maxChars: Int = 4_000,
    ) {
        init {
            require(maxChars > 0) { "soniox.context.max-chars 는 양수여야 합니다: maxChars=$maxChars" }
        }
    }

    /**
     * 소리가 안 갈 때 업체 연결을 붙잡는 설정. 업체는 오디오도 keepalive 도 20초 넘게 안 오면 연결을 닫는다
     * (`SonioxRealtimeTranscriptionConnection.keepalive`).
     */
    data class KeepaliveProperties(
        /**
         * 이만큼 소리가 안 오면 보낸다. 전사 갈래가 1초마다 본다. 최악의 간격 `idleAfter + 1s` 가
         * 업체 상한(20초) 안에 들어가야 한다.
         */
        val idleAfter: Duration,
        /**
         * 이만큼 지나도 소리가 안 오면 그만 보낸다.
         *
         * 업체는 스트림 전체 길이로 과금한다 — 처리한 오디오 기준이 아니다. 끊긴 회의를
         * 영영 붙잡고 있으면 그만큼 돈이 나간다. 업체가 닫은 뒤 소리가 다시 오면 그때 새로 연다.
         */
        val maxIdle: Duration,
    )

    /**
     * 발화를 어디서 끊을지.
     *
     * 업체는 침묵이 아니라 의미로 끊는다 — 쉬지 않고 말하면 끊을 이유를 못 찾아서 발화가
     * 끝없이 길어진다. 131초·2,045자짜리 한 발화도 나온다.
     *
     * [maxDelay] 는 발화 길이 상한이 아니다. 「말이 멈춘 뒤」 기다리는 상한이라 쉬지 않고
     * 말하는 동안에는 관여하지 않는다. 길이는 업체가 아니라 서버가 [UtteranceProperties.maxLength] 로 막는다.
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
        /** `500ms`~`3s`. 말이 멈춘 뒤 기다리는 상한. null 이면 업체 기본(2s). */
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
