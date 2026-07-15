package com.heymoa.transcription.presentation.ws.dto

import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

enum class TranscriptionErrorCode {
    INVALID_CLIENT_MESSAGE,
    INVALID_AUDIO_FRAME,
    OPENAI_CONNECTION_FAILED,
    OPENAI_TRANSCRIPTION_FAILED,
    INTERNAL_ERROR,
    ;

    companion object {
        fun from(code: TranscriptionStreamEvent.Code): TranscriptionErrorCode = valueOf(code.name)
    }
}
