package com.heymoa.transcription.domain

enum class TranscriptionSessionEndReason {
    CLIENT_DISCONNECTED,
    READY_TIMEOUT,
    STT_FAILURE,
    AUDIO_ARCHIVE_FAILURE,
    INTERNAL_ERROR,
}
