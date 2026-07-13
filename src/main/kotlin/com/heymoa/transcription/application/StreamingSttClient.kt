package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.AudioFormat

interface StreamingSttClient {
    fun open(
        sessionId: String,
        audioFormat: AudioFormat,
        onEvent: (StreamingSttEvent) -> Unit,
    ): StreamingSttConnection
}
