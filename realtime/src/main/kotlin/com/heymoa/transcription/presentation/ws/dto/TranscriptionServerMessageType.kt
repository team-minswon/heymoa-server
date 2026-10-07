package com.heymoa.transcription.presentation.ws.dto

import com.fasterxml.jackson.annotation.JsonValue

enum class TranscriptionServerMessageType(@get:JsonValue val value: String) {
    CONNECTED("connected"),
    PARTIAL("partial"),
    FINAL("final"),
    ACK("ack"),
    CAPTURE_STATE("capture_state"),
    REATTACH("reattach"),
    SUPERSEDED("superseded"),
    COMPLETED("completed"),
    ERROR("error"),
}
