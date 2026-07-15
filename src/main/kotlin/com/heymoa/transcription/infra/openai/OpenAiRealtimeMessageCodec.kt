package com.heymoa.transcription.infra.openai

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import java.util.Base64

class OpenAiRealtimeMessageCodec(private val objectMapper: ObjectMapper) {
    fun sessionUpdate(delay: OpenAiTranscriptionDelay): String {
        val root = objectMapper.createObjectNode()
        root.put("type", "session.update")
        val session = root.putObject("session")
        session.put("type", "transcription")
        val input = session.putObject("audio").putObject("input")
        input.putObject("format")
            .put("type", "audio/pcm")
            .put("rate", 24_000)
        input.putObject("transcription")
            .put("model", "gpt-realtime-whisper")
            .put("language", "ko")
            .put("delay", delay.name.lowercase())
        input.putNull("turn_detection")
        return objectMapper.writeValueAsString(root)
    }

    fun appendAudio(audio: ByteArray): String = objectMapper.writeValueAsString(
        objectMapper.createObjectNode()
            .put("type", "input_audio_buffer.append")
            .put("audio", Base64.getEncoder().encodeToString(audio)),
    )

    fun commit(): String = """{"type":"input_audio_buffer.commit"}"""

    fun decode(payload: String): OpenAiRealtimeTranscriptionEvent? {
        val root = try {
            objectMapper.readTree(payload)
        } catch (exception: Exception) {
            throw OpenAiRealtimeTranscriptionException.Protocol("OpenAI protocol JSON을 해석할 수 없습니다.", exception)
        }
        val type = root.requiredText("type")
        return when (type) {
            "session.created" -> OpenAiRealtimeTranscriptionEvent.SessionCreated

            "session.updated" -> OpenAiRealtimeTranscriptionEvent.SessionUpdated

            "input_audio_buffer.committed" -> OpenAiRealtimeTranscriptionEvent.AudioCommitted(
                root.requiredText("item_id"),
            )

            "conversation.item.input_audio_transcription.delta" -> OpenAiRealtimeTranscriptionEvent.Delta(
                root.requiredText("item_id"),
                root.requiredText("delta", allowEmpty = true),
            )

            "conversation.item.input_audio_transcription.completed" -> OpenAiRealtimeTranscriptionEvent.Completed(
                root.requiredText("item_id"),
                root.requiredText("transcript", allowEmpty = true),
            )

            "conversation.item.input_audio_transcription.failed" -> OpenAiRealtimeTranscriptionEvent.Failed(
                root.optionalText("item_id"),
                root.optionalText("event_id"),
                root.path("error").optionalText("code"),
                root.path("error").requiredText("message"),
            )

            "error" -> OpenAiRealtimeTranscriptionEvent.Error(
                root.optionalText("event_id"),
                root.path("error").optionalText("code"),
                root.path("error").requiredText("message"),
            )

            else -> {
                if (type.endsWith(".failed") || type.endsWith("error")) {
                    throw OpenAiRealtimeTranscriptionException.Protocol(
                        "OpenAI protocol terminal event를 지원하지 않습니다: $type",
                    )
                }
                logger.debug("Ignoring OpenAI realtime event: {}", type)
                null
            }
        }
    }

    private fun JsonNode.requiredText(field: String, allowEmpty: Boolean = false): String {
        val value = path(field)
        if (!value.isTextual || (!allowEmpty && value.asText().isBlank())) {
            throw OpenAiRealtimeTranscriptionException.Protocol("OpenAI protocol 필수 문자열이 없습니다: $field")
        }
        return value.asText()
    }

    private fun JsonNode.optionalText(field: String): String? = path(field)
        .takeIf { it.isTextual && it.asText().isNotBlank() }
        ?.asText()

    companion object {
        private val logger = LoggerFactory.getLogger(OpenAiRealtimeMessageCodec::class.java)
    }
}
