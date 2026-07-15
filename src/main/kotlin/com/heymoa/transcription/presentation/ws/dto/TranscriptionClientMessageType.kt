package com.heymoa.transcription.presentation.ws.dto

import com.fasterxml.jackson.annotation.JsonValue

enum class TranscriptionClientMessageType(@get:JsonValue val value: String) {
    COMMIT("commit"),
    STOP("stop"),
}
