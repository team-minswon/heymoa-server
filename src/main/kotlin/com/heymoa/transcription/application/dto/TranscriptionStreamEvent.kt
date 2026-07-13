package com.heymoa.transcription.application.dto

sealed interface TranscriptionStreamEvent {
    data class Connected(val sessionId: String) : TranscriptionStreamEvent

    data class Partial(val segmentKey: String, val text: String) : TranscriptionStreamEvent

    data class Final(
        val segmentId: String,
        val segmentKey: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long?,
        val endedAtMs: Long?,
    ) : TranscriptionStreamEvent

    data class Completed(val sessionId: String) : TranscriptionStreamEvent

    data class Error(val code: Code, val message: String) : TranscriptionStreamEvent

    enum class Code {
        INVALID_AUDIO,
        SESSION_NOT_ACTIVE,
        STT_STREAM_FAILED,
        AUDIO_ARCHIVE_FAILED,
        INTERNAL_ERROR,
    }
}
