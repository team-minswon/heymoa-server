package com.heymoa.transcription.application.dto

sealed interface TranscriptionStreamEvent {
    data class Connected(val sessionId: String) : TranscriptionStreamEvent

    data class Partial(val utteranceId: String, val text: String) : TranscriptionStreamEvent

    data class Final(
        val segmentId: String,
        val utteranceId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
    ) : TranscriptionStreamEvent

    data class Completed(val sessionId: String) : TranscriptionStreamEvent

    data class Error(val code: Code, val message: String) : TranscriptionStreamEvent

    enum class Code {
        INVALID_CLIENT_MESSAGE,
        INVALID_AUDIO_FRAME,
        OPENAI_CONNECTION_FAILED,
        OPENAI_TRANSCRIPTION_FAILED,
        INTERNAL_ERROR,
    }
}
