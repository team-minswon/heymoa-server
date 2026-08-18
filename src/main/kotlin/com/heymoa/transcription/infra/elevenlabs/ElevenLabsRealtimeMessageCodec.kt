package com.heymoa.transcription.infra.elevenlabs

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.transcription.domain.CaptureContract
import org.slf4j.LoggerFactory
import java.util.Base64

class ElevenLabsRealtimeMessageCodec(private val objectMapper: ObjectMapper) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun inputAudio(audio: ByteArray): String = inputAudio(Base64.getEncoder().encodeToString(audio), false)

    fun commit(): String = inputAudio("", true)

    fun decode(payload: String): ElevenLabsRealtimeTranscriptionEvent? {
        val root = try {
            objectMapper.readTree(payload)
        } catch (exception: Exception) {
            throw ElevenLabsRealtimeTranscriptionException.Protocol(
                "ElevenLabs protocol JSON을 해석할 수 없습니다.",
                exception,
            )
        }
        return when (val messageType = root.requiredText("message_type")) {
            "session_started" -> decodeSessionStarted(root)

            "partial_transcript" -> ElevenLabsRealtimeTranscriptionEvent.Partial(root.requiredText("text"))

            "committed_transcript" -> ElevenLabsRealtimeTranscriptionEvent.Committed(root.requiredText("text"))

            "committed_transcript_with_timestamps" ->
                ElevenLabsRealtimeTranscriptionEvent.CommittedWithTimestamps(root.requiredText("text"))

            in ERROR_TYPES -> ElevenLabsRealtimeTranscriptionEvent.Error(messageType, root.requiredText("error"))

            else -> {
                log.debug("사용하지 않는 ElevenLabs realtime event 무시: messageType={}", messageType)
                null
            }
        }
    }

    private fun inputAudio(audioBase64: String, commit: Boolean): String = objectMapper.createObjectNode()
        .put("message_type", "input_audio_chunk")
        .put("audio_base_64", audioBase64)
        .put("commit", commit)
        .put("sample_rate", SAMPLE_RATE)
        .toString()

    private fun decodeSessionStarted(root: JsonNode): ElevenLabsRealtimeTranscriptionEvent.SessionStarted {
        val config = root.path("config")
        if (!config.isObject) {
            throw ElevenLabsRealtimeTranscriptionException.Protocol(
                "ElevenLabs protocol session config가 없습니다.",
            )
        }
        return ElevenLabsRealtimeTranscriptionEvent.SessionStarted(
            sessionId = root.requiredText("session_id"),
            config = ElevenLabsRealtimeTranscriptionEvent.SessionConfig(
                modelId = config.optionalText("model_id"),
                audioFormat = config.optionalText("audio_format"),
                sampleRate = config.optionalInt("sample_rate"),
                includeTimestamps = config.optionalBoolean("include_timestamps"),
                commitStrategy = config.optionalText("commit_strategy"),
                vadCommitStrategy = config.optionalBoolean("vad_commit_strategy"),
            ),
        )
    }

    private fun JsonNode.requiredText(field: String): String {
        val value = path(field)
        if (!value.isTextual) {
            throw ElevenLabsRealtimeTranscriptionException.Protocol(
                "ElevenLabs protocol 필수 문자열이 없습니다: $field",
            )
        }
        return value.asText()
    }

    private fun JsonNode.optionalText(field: String): String? {
        val value = get(field) ?: return null
        if (!value.isTextual) throw invalidOptionalField(field)
        return value.asText()
    }

    private fun JsonNode.optionalInt(field: String): Int? {
        val value = get(field) ?: return null
        if (!value.isIntegralNumber) throw invalidOptionalField(field)
        return value.asInt()
    }

    private fun JsonNode.optionalBoolean(field: String): Boolean? {
        val value = get(field) ?: return null
        if (!value.isBoolean) throw invalidOptionalField(field)
        return value.asBoolean()
    }

    private fun invalidOptionalField(field: String) = ElevenLabsRealtimeTranscriptionException.Protocol(
        "ElevenLabs protocol field 형식이 올바르지 않습니다: $field",
    )

    companion object {
        /**
         * **브라우저가 보내는 것과 같아야 한다** (APP-415). web 이 16 kHz 로 내려왔으므로 여기도
         * 같이 내린다 — 다르면 업체가 다른 속도로 읽어 음정과 시각이 통째로 어긋난다.
         */
        const val SAMPLE_RATE = CaptureContract.SAMPLE_RATE

        private val ERROR_TYPES = setOf(
            "error",
            "auth_error",
            "quota_exceeded",
            "commit_throttled",
            "unaccepted_terms",
            "unaccepted_terms_error",
            "rate_limited",
            "queue_overflow",
            "resource_exhausted",
            "session_time_limit_exceeded",
            "input_error",
            "chunk_size_exceeded",
            "insufficient_audio_activity",
            "transcriber_error",
        )
    }
}
