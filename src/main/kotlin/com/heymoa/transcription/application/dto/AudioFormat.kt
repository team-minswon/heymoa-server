package com.heymoa.transcription.application.dto

data class AudioFormat(
    val mimeType: String,
    val sampleRate: Int,
    val channels: Int,
)
