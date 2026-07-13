package com.heymoa.transcription.presentation.ws.dto

import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

data class TranscriptionServerMessage(
    val type: TranscriptionServerMessageType,
    val sessionId: String? = null,
    val segmentId: String? = null,
    val segmentKey: String? = null,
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
                segmentKey = event.segmentKey,
                text = event.text,
            )

            is TranscriptionStreamEvent.Final -> TranscriptionServerMessage(
                type = TranscriptionServerMessageType.FINAL,
                segmentId = event.segmentId,
                segmentKey = event.segmentKey,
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
