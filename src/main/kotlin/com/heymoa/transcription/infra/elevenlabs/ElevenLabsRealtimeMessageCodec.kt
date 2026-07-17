package com.heymoa.transcription.infra.elevenlabs

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import java.util.Base64

class ElevenLabsRealtimeMessageCodec(private val objectMapper: ObjectMapper) {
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
            "session_started" -> ElevenLabsRealtimeTranscriptionEvent.SessionStarted(root.requiredText("session_id"))

            "partial_transcript" -> ElevenLabsRealtimeTranscriptionEvent.Partial(root.requiredText("text"))

            "committed_transcript" -> ElevenLabsRealtimeTranscriptionEvent.Committed(root.requiredText("text"))

            "committed_transcript_with_timestamps" ->
                ElevenLabsRealtimeTranscriptionEvent.CommittedWithTimestamps(root.requiredText("text"))

            in ERROR_TYPES -> ElevenLabsRealtimeTranscriptionEvent.Error(messageType, root.requiredText("error"))

            else -> {
                logger.debug("사용하지 않는 ElevenLabs realtime event 무시: messageType={}", messageType)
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

    private fun JsonNode.requiredText(field: String): String {
        val value = path(field)
        if (!value.isTextual) {
            throw ElevenLabsRealtimeTranscriptionException.Protocol(
                "ElevenLabs protocol 필수 문자열이 없습니다: $field",
            )
        }
        return value.asText()
    }

    companion object {
        const val SAMPLE_RATE = 24_000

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
        private val logger = LoggerFactory.getLogger(ElevenLabsRealtimeMessageCodec::class.java)
    }
}
