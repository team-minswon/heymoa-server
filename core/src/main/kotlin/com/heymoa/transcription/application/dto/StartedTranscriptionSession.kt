package com.heymoa.transcription.application.dto

data class StartedTranscriptionSession(
    val session: TranscriptionSessionResult,
    val created: Boolean,
    val firstRecording: Boolean = false,
)
