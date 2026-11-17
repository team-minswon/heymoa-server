package com.heymoa.transcription.infra.soniox

import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.dto.RealtimeTranscriptionEvent
import com.heymoa.transcription.application.dto.TranscriptionContext
import com.heymoa.transcription.domain.TranscriptToken
import org.slf4j.LoggerFactory
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/** Soniox 는 URL 쿼리가 아니라 연결 직후 JSON 한 통으로 설정을 받습니다. */
class SonioxRealtimeMessageCodec(private val objectMapper: ObjectMapper) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 설정 필드: https://soniox.com/docs/api-reference/stt/websocket-api
    fun configure(
        soniox: TranscriptionProperties.SonioxProperties,
        sampleRate: Int,
        channelCount: Int,
        meeting: TranscriptionContext = TranscriptionContext.EMPTY,
    ): String {
        val endpoint = soniox.endpointDetection
        val node = objectMapper.createObjectNode()
            .put("api_key", soniox.apiKey)
            .put("model", soniox.model)
            // `auto` 는 컨테이너 포맷만 판별해 헤더 없는 PCM 에 안 맞습니다
            .put("audio_format", AUDIO_FORMAT)
            .put("sample_rate", sampleRate)
            .put("num_channels", channelCount)
            // 켜야 <end> 가 나옵니다
            .put("enable_endpoint_detection", endpoint.enabled)
        endpoint.latencyAdjustmentLevel?.let { node.put("endpoint_latency_adjustment_level", it) }
        endpoint.sensitivity?.let { node.put("endpoint_sensitivity", it) }
        endpoint.maxDelay?.let { node.put("max_endpoint_delay_ms", it.toMillis()) }
        node.put("enable_language_identification", soniox.enableLanguageIdentification)
        node.put("enable_speaker_diarization", soniox.enableSpeakerDiarization)
        if (soniox.languageHints.isNotEmpty()) {
            node.putArray("language_hints").apply { soniox.languageHints.forEach { add(it) } }
        }
        soniox.languageHintsStrict?.let { node.put("language_hints_strict", it) }
        // `${'$'}{SONIOX_CONTEXT_TEXT:}` 는 null 이 아니라 빈 문자열로 옵니다
        val merged = TranscriptionContext(
            general = meeting.general,
            terms = meeting.terms + soniox.context.terms,
            text = listOfNotNull(soniox.context.text, meeting.text)
                .filter { it.isNotBlank() }
                .joinToString("\n")
                .ifEmpty { null },
        )
        // 업체는 맥락 전체가 8,000 토큰을 넘으면 연결 시작을 거절합니다
        val deduped = merged.deduped()
        val capped = merged.capped(soniox.context.maxChars)
        val beforeChars = deduped.totalChars
        if (capped.totalChars < beforeChars) {
            log.warn(
                "전사 맥락 상한 적용: beforeChars={}, afterChars={}, droppedTermCount={}",
                beforeChars,
                capped.totalChars,
                deduped.terms.size - capped.terms.size,
            )
        }
        val contextText = capped.text
        val terms = capped.terms
        val general = capped.general
        if (contextText != null || terms.isNotEmpty() || general.isNotEmpty()) {
            node.putObject("context").apply {
                if (general.isNotEmpty()) {
                    putArray("general").apply {
                        general.forEach { (key, value) -> addObject().put("key", key).put("value", value) }
                    }
                }
                contextText?.let { put("text", it) }
                if (terms.isNotEmpty()) putArray("terms").apply { terms.forEach { add(it) } }
            }
        }
        return node.toString()
    }

    /** 종료 메시지가 `{"tokens":[…], "finished":true}` 한 통으로 와서 한 메시지가 이벤트 둘일 수 있습니다. */
    fun decode(payload: String): List<RealtimeTranscriptionEvent> {
        val root = try {
            objectMapper.readTree(payload)
        } catch (exception: Exception) {
            throw SonioxRealtimeTranscriptionException.Protocol("Soniox protocol JSON 을 해석할 수 없습니다.", exception)
        }
        if (!root.path("error_code").isMissingNode) {
            return listOf(
                RealtimeTranscriptionEvent.Error(
                    code = root.path("error_code").asString(),
                    message = root.path("error_message").asString("알 수 없는 오류"),
                    // 업체가 릴리스 간 안정적이라고 보증한 필드라 이 값으로 분기합니다
                    type = root.path("error_type").asString(""),
                ),
            )
        }

        val events = mutableListOf<RealtimeTranscriptionEvent>()
        val tokens = root.path("tokens")
        if (tokens.isArray && !tokens.isEmpty) {
            events += RealtimeTranscriptionEvent.Tokens(tokens.values().map(::decodeToken))
        }
        if (root.path("finished").asBoolean(false)) {
            events += RealtimeTranscriptionEvent.Finished
        }
        if (events.isEmpty()) {
            // 업체가 필드를 늘려도 죽지 않게 모르는 메시지는 넘깁니다
            log.debug("Soniox 이벤트 무시: keyCount={}", root.propertyNames().toList().size)
        }
        return events
    }

    private fun decodeToken(node: JsonNode): TranscriptToken = TranscriptToken(
        text = node.path("text").asString(""),
        startMs = node.path("start_ms").asLong(0),
        endMs = node.path("end_ms").asLong(0),
        isFinal = node.path("is_final").asBoolean(false),
        confidence = node.path("confidence").takeIf { it.isNumber }?.asDouble(),
        language = node.path("language").takeIf { it.isString }?.asString(),
        extra = node.properties()
            .filter { it.key !in RESERVED_KEYS && it.value.isValueNode && !it.value.isTooLong() }
            .associate { it.key to objectMapper.treeToValue(it.value, Any::class.java) },
    )

    private fun JsonNode.isTooLong() = isString && asString().length > MAX_EXTRA_STRING

    companion object {
        private val RESERVED_KEYS = setOf(
            "text", "start_ms", "end_ms", "is_final", "confidence", "language",
            "startMs", "endMs", "isFinal", "isMarker", "isEndMarker", "isFinalizeMarker", "extra",
        )
        private const val MAX_EXTRA_STRING = 200

        const val AUDIO_FORMAT = "pcm_s16le"
    }
}
