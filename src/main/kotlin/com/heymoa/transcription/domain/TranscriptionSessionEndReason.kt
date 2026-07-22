package com.heymoa.transcription.domain

enum class TranscriptionSessionEndReason {
    READY_TIMEOUT,
    CLIENT_DISCONNECTED,
    CLIENT_PROTOCOL_ERROR,
    STT_PROVIDER_ERROR,
    INTERNAL_ERROR,
    MEETING_ENDED,
    MEETING_PAUSED,
}
