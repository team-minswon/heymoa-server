package com.heymoa.transcription.presentation.api.dto

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size

@Schema(description = "전사 세션 시작 요청")
data class StartTranscriptionSessionRequest(
    @field:Valid
    val audioFormat: AudioFormatRequest,
) {
    data class AudioFormatRequest(
        @field:NotBlank
        @field:Size(max = 100)
        val mimeType: String,
        @field:Positive
        val sampleRate: Int,
        @field:Positive
        val channels: Int,
    )
}
