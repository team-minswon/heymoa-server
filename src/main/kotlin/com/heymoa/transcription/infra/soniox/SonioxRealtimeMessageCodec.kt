package com.heymoa.transcription.infra.soniox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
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
    fun configure(apiKey: String, model: String, sampleRate: Int, channelCount: Int): String =
        objectMapper.createObjectNode()
            .put("api_key", apiKey)
            .put("model", model)
            // `auto` 를 안 쓴다 — 컨테이너 포맷만 판별하므로 헤더 없는 PCM 에 안 맞는다.
            // 명시하면 어느 바이트에서 시작해도 유효해서 재연결 때 브라우저가 아무것도 안 해도 된다.
            .put("audio_format", AUDIO_FORMAT)
            .put("sample_rate", sampleRate)
            .put("num_channels", channelCount)
            // 켜야 <end> 가 나온다. 발화 경계가 여기서 온다
            .put("enable_endpoint_detection", true)
            .put("enable_language_identification", true)
            // 실시간 화자 분리는 끈다 — 화자는 PRO-32 가 회의 뒤에 채운다
            .put("enable_speaker_diarization", false)
            .apply { putArray("language_hints").apply { LANGUAGE_HINTS.forEach { add(it) } } }
            .toString()

    /**
     * 그때까지를 확정하라. 응답의 `<fin>` 토큰이 「여기까지가 끝」이다.
     *
     * https://soniox.com/docs/stt/rt/manual-finalization
     */
    fun finalize(): String = objectMapper.createObjectNode().put("type", "finalize").toString()

    fun decode(payload: String): SonioxRealtimeTranscriptionEvent? {
        val root = try {
            objectMapper.readTree(payload)
        } catch (exception: Exception) {
            throw SonioxRealtimeTranscriptionException.Protocol("Soniox protocol JSON 을 해석할 수 없습니다.", exception)
        }
        return when {
            root.path("error_code").isMissingNode.not() -> SonioxRealtimeTranscriptionEvent.Error(
                code = root.path("error_code").asText(),
                message = root.path("error_message").asText("알 수 없는 오류"),
            )

            root.path("tokens").isArray -> SonioxRealtimeTranscriptionEvent.Tokens(
                root.path("tokens").map(::decodeToken),
            )

            root.path("finished").asBoolean(false) -> SonioxRealtimeTranscriptionEvent.Finished

            else -> {
                // 업체가 필드를 늘릴 때마다 죽으면 안 된다. 관측용 값(total_audio_proc_ms 등)이 여기 온다
                log.debug("사용하지 않는 Soniox event 무시: keys={}", root.fieldNames().asSequence().toList())
                null
            }
        }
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
