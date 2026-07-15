package com.heymoa.transcription.domain

enum class TranscriptionSessionEndReason {
    READY_TIMEOUT,
    CLIENT_DISCONNECTED,
    CLIENT_PROTOCOL_ERROR,
    OPENAI_ERROR,
    INTERNAL_ERROR,
}
