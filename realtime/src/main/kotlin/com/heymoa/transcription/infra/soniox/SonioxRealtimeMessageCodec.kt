package com.heymoa.transcription.infra.soniox

import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.dto.TranscriptionContext
import com.heymoa.transcription.domain.TranscriptToken
import org.slf4j.LoggerFactory
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * Soniox 는 URL 쿼리가 아니라 연결 직후 JSON 한 통으로 설정을 받는다.
 */
class SonioxRealtimeMessageCodec(private val objectMapper: ObjectMapper) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * [sampleRate] 와 [channelCount] 를 세션 열에서 받는다. 상수로 박지 않는 이유는
     * 기기가 계약값을 못 열 수 있고, 나중에 계약을 바꿔도 옛 세션의 좌표가 안 밀려야 하기 때문이다.
     *
     * 키 순서와 기본값은 `SonioxConfigMessageSnapshotTest` 가 고정한다.
     * null 인 옵션은 키째 안 싣는다.
     */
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
            // `auto` 를 안 쓴다 — 컨테이너 포맷만 판별하므로 헤더 없는 PCM 에 안 맞는다.
            // 명시하면 어느 바이트에서 시작해도 유효해서 재연결 때 브라우저가 아무것도 안 해도 된다.
            .put("audio_format", AUDIO_FORMAT)
            .put("sample_rate", sampleRate)
            .put("num_channels", channelCount)
            // 켜야 <end> 가 나온다. 발화 경계가 여기서 온다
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
        // 전역 설정(`SONIOX_CONTEXT_*`)에 이 회의의 맥락을 얹는다. 둘 다 비면 `context` 키째 안 싣는다.
        // `${'$'}{SONIOX_CONTEXT_TEXT:}` 는 null 이 아니라 빈 문자열로 온다
        val merged = TranscriptionContext(
            general = meeting.general,
            terms = meeting.terms + soniox.context.terms,
            text = listOfNotNull(soniox.context.text, meeting.text)
                .filter { it.isNotBlank() }
                .joinToString("\n")
                .ifEmpty { null },
        )
        // 업체는 맥락 전체가 8,000 토큰을 넘으면 연결 시작을 거절한다. 값은 로그에 안 남기고 크기만 남긴다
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

    /**
     * 한 메시지가 이벤트 둘일 수 있다. 종료 메시지가 `{"tokens":[…], "finished":true}` 로
     * 오기 때문이다 — `tokens` 를 먼저 보고 거기서 끊으면 `finished` 에 영영 도달하지 못하고,
     * 그러면 종료를 기다리는 `stop` 이 매번 시간 초과로 죽는다.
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
                    code = root.path("error_code").asString(),
                    message = root.path("error_message").asString("알 수 없는 오류"),
                    // 분기는 이 값으로 한다. 업체가 릴리스 간 안정적이라고 보증한 필드다
                    type = root.path("error_type").asString(""),
                ),
            )
        }

        val events = mutableListOf<SonioxRealtimeTranscriptionEvent>()
        val tokens = root.path("tokens")
        // 빈 배열은 안 싣는다 — 종료 메시지의 `tokens: []` 가 빈 Tokens 이벤트를 만들 이유가 없다
        if (tokens.isArray && !tokens.isEmpty) {
            events += SonioxRealtimeTranscriptionEvent.Tokens(tokens.values().map(::decodeToken))
        }
        // 토큰 다음이다. 남은 확정 토큰이 종료보다 먼저 발화로 나가야 한다
        if (root.path("finished").asBoolean(false)) {
            events += SonioxRealtimeTranscriptionEvent.Finished
        }
        if (events.isEmpty()) {
            // 업체가 필드를 늘릴 때마다 죽으면 안 된다. 관측용 값(total_audio_proc_ms 등)이 여기 온다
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
        // 업체가 읽는 여섯 필드와, 그 값을 tokens 열에 쓸 때 쓰는 이름. 겹치면 JSON 에 같은 키가 둘 나간다
        private val RESERVED_KEYS = setOf(
            "text", "start_ms", "end_ms", "is_final", "confidence", "language",
            "startMs", "endMs", "isFinal", "isMarker", "isEndMarker", "isFinalizeMarker", "extra",
        )
        private const val MAX_EXTRA_STRING = 200

        /** 브라우저가 보내는 그대로다. 바꾸려면 `CaptureContract` 와 web 을 같이 고쳐야 한다. */
        const val AUDIO_FORMAT = "pcm_s16le"
    }
}
