package com.heymoa.transcription.infra

import com.heymoa.transcription.infra.openai.OpenAiTranscriptionDelay
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize
import java.net.URI
import java.time.Duration

@ConfigurationProperties(prefix = "transcription")
data class TranscriptionProperties(
    val readyTimeout: Duration,
    val websocket: WebSocketProperties,
    val openai: OpenAiProperties,
) {
    data class WebSocketProperties(
        val maxBinaryMessageSize: DataSize,
        val maxTextMessageSize: DataSize,
        val idleTimeout: Duration,
        val sendTimeLimit: Duration,
        val sendBufferSize: DataSize,
    )

    data class OpenAiProperties(
        val apiKey: String,
        val endpoint: URI,
        val delay: OpenAiTranscriptionDelay,
        val connectTimeout: Duration,
        val finalDrainTimeout: Duration,
        val maxCommitAudioDuration: Duration,
    )
}
