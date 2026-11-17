package com.heymoa.transcription.application.dto

data class StartTranscriptionSessionCommand(
    val userId: String,
    val noteId: String,
    val clientInstanceId: String? = null,
)
