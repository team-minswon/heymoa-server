package com.heymoa.transcription.presentation.ws.dto

import com.fasterxml.jackson.annotation.JsonValue
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

enum class TranscriptionErrorCode(@get:JsonValue val value: String) {
    INVALID_AUDIO("invalid_audio"),
    SESSION_NOT_ACTIVE("session_not_active"),
    STT_STREAM_FAILED("stt_stream_failed"),
    AUDIO_ARCHIVE_FAILED("audio_archive_failed"),
    INTERNAL_ERROR("internal_error"),
    ;

    companion object {
        fun from(code: TranscriptionStreamEvent.Code): TranscriptionErrorCode = valueOf(code.name)
    }
}
