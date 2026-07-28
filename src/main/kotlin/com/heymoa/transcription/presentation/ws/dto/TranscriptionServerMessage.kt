package com.heymoa.transcription.presentation.ws.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

@JsonInclude(JsonInclude.Include.NON_NULL)
data class TranscriptionServerMessage(
    val type: TranscriptionServerMessageType,
    val sessionId: String? = null,
    val transcriptionSessionId: String? = null,
    val segmentId: String? = null,
    val utteranceId: String? = null,
    val sequence: Long? = null,
    val text: String? = null,
    val startedAtMs: Long? = null,
    val endedAtMs: Long? = null,
    val code: TranscriptionErrorCode? = null,
    val message: String? = null,
) {
    companion object {
        fun from(event: TranscriptionStreamEvent): TranscriptionServerMessage = when (event) {
            is TranscriptionStreamEvent.Connected -> TranscriptionServerMessage(
                type = TranscriptionServerMessageType.CONNECTED,
                sessionId = event.sessionId,
            )

            is TranscriptionStreamEvent.Partial -> TranscriptionServerMessage(
                type = TranscriptionServerMessageType.PARTIAL,
                utteranceId = event.utteranceId,
                text = event.text,
            )

            is TranscriptionStreamEvent.Final -> TranscriptionServerMessage(
                type = TranscriptionServerMessageType.FINAL,
                transcriptionSessionId = event.transcriptionSessionId,
                segmentId = event.segmentId,
                utteranceId = event.utteranceId,
                sequence = event.sequence,
                text = event.text,
                startedAtMs = event.startedAtMs,
                endedAtMs = event.endedAtMs,
            )

            is TranscriptionStreamEvent.Completed -> TranscriptionServerMessage(
                type = TranscriptionServerMessageType.COMPLETED,
                sessionId = event.sessionId,
            )

            is TranscriptionStreamEvent.Error -> TranscriptionServerMessage(
                type = TranscriptionServerMessageType.ERROR,
                code = TranscriptionErrorCode.from(event.code),
                message = event.message,
            )
        }
    }
}
