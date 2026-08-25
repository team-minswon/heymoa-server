package com.heymoa.transcription.infra.soniox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory

/**
 * Soniox 는 **URL 쿼리가 아니라 연결 직후 JSON 한 통**으로 설정을 받는다.
 * ElevenLabs 와 다른 자리가 여기 하나다.
 */
class SonioxRealtimeMessageCodec(private val objectMapper: ObjectMapper) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * [sampleRate] 와 [channelCount] 를 **세션 열에서 받는다.** 상수로 박지 않는 이유는
     * 기기가 계약값을 못 열 수 있고, 나중에 계약을 바꿔도 옛 세션의 좌표가 안 밀려야 하기 때문이다.
     */
    // 설정 필드: https://soniox.com/docs/api-reference/stt/websocket-api
    fun configure(
        apiKey: String,
        model: String,
        sampleRate: Int,
        channelCount: Int,
        endpointDetection: TranscriptionProperties.EndpointDetectionProperties,
    ): String = objectMapper.createObjectNode()
        .put("api_key", apiKey)
        .put("model", model)
        // `auto` 를 안 쓴다 — 컨테이너 포맷만 판별하므로 헤더 없는 PCM 에 안 맞는다.
        // 명시하면 어느 바이트에서 시작해도 유효해서 재연결 때 브라우저가 아무것도 안 해도 된다.
        .put("audio_format", AUDIO_FORMAT)
        .put("sample_rate", sampleRate)
        .put("num_channels", channelCount)
        // 켜야 <end> 가 나온다. 발화 경계가 여기서 온다
        .put("enable_endpoint_detection", true)
        // 뒤 둘은 **v5 전용**이다. 옛 모델로 내리면 업체가 세션을 거절한다
        .put("endpoint_latency_adjustment_level", endpointDetection.latencyAdjustmentLevel)
        .put("endpoint_sensitivity", endpointDetection.sensitivity)
        .put("max_endpoint_delay_ms", endpointDetection.maxDelay.toMillis())
        .put("enable_language_identification", true)
        // 실시간 화자 분리는 끈다 — 화자는 PRO-32 가 회의 뒤에 채운다
        .put("enable_speaker_diarization", false)
        .apply { putArray("language_hints").apply { LANGUAGE_HINTS.forEach { add(it) } } }
        .toString()

    /**
     * **한 메시지가 이벤트 둘일 수 있다.** 종료 메시지가 `{"tokens":[…], "finished":true}` 로
     * 오기 때문이다 — `tokens` 를 먼저 보고 거기서 끊으면 `finished` 에 영영 도달하지 못하고,
     * 그러면 종료를 기다리는 `stop` 이 **매번 시간 초과로 죽는다.** 실제로 그랬다.
     */
    fun decode(payload: String): List<SonioxRealtimeTranscriptionEvent> {
        val root = try {
            objectMapper.readTree(payload)
        } catch (exception: Exception) {
            throw SonioxRealtimeTranscriptionException.Protocol("Soniox protocol JSON 을 해석할 수 없습니다.", exception)
        }
        if (!root.path("error_code").isMissingNode) {
            return listOf(
                SonioxRealtimeTranscriptionEvent.Error(
                    code = root.path("error_code").asText(),
                    message = root.path("error_message").asText("알 수 없는 오류"),
                    // **분기는 이 값으로 한다.** 업체가 릴리스 간 안정적이라고 보증한 필드다
                    type = root.path("error_type").asText(""),
                ),
            )
        }

        val events = mutableListOf<SonioxRealtimeTranscriptionEvent>()
        val tokens = root.path("tokens")
        // 빈 배열은 안 싣는다 — 종료 메시지의 `tokens: []` 가 빈 Tokens 이벤트를 만들 이유가 없다
        if (tokens.isArray && !tokens.isEmpty) {
            events += SonioxRealtimeTranscriptionEvent.Tokens(tokens.map(::decodeToken))
        }
        // **토큰 다음이다.** 남은 확정 토큰이 종료보다 먼저 발화로 나가야 한다
        if (root.path("finished").asBoolean(false)) {
            events += SonioxRealtimeTranscriptionEvent.Finished
        }
        if (events.isEmpty()) {
            // 업체가 필드를 늘릴 때마다 죽으면 안 된다. 관측용 값(total_audio_proc_ms 등)이 여기 온다
            log.debug("사용하지 않는 Soniox event 무시: keys={}", root.fieldNames().asSequence().toList())
        }
        return events
    }

    private fun decodeToken(node: JsonNode): SonioxRealtimeTranscriptionEvent.Token =
        SonioxRealtimeTranscriptionEvent.Token(
            text = node.path("text").asText(""),
            startMs = node.path("start_ms").asLong(0),
            endMs = node.path("end_ms").asLong(0),
            isFinal = node.path("is_final").asBoolean(false),
            confidence = node.path("confidence").takeIf { it.isNumber }?.asDouble(),
            language = node.path("language").takeIf { it.isTextual }?.asText(),
        )

    companion object {
        /** 브라우저가 보내는 그대로다. 바꾸려면 `CaptureContract` 와 web 을 같이 고쳐야 한다. */
        const val AUDIO_FORMAT = "pcm_s16le"

        /** 한영 혼용은 둘 다 넣는다. */
        private val LANGUAGE_HINTS = listOf("ko", "en")
    }
}
