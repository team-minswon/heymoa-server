package com.heymoa.transcription.presentation.ws.dto

import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

enum class TranscriptionErrorCode {
    INVALID_CLIENT_MESSAGE,
    INVALID_AUDIO_FRAME,
    STT_CONNECTION_FAILED,
    STT_TRANSCRIPTION_FAILED,
    INTERNAL_ERROR,

    NOT_SESSION_OWNER,

    SESSION_NOT_CONNECTABLE,
    ;

    companion object {
        fun from(code: TranscriptionStreamEvent.Code): TranscriptionErrorCode = valueOf(code.name)
    }
}
