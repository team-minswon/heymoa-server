package com.heymoa.transcription.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize
import java.net.URI
import java.time.Duration

@ConfigurationProperties(prefix = "transcription")
data class TranscriptionProperties(
    val readyTimeout: Duration,
    val websocket: WebSocketProperties,
    val elevenlabs: ElevenLabsProperties,
) {
    data class WebSocketProperties(
        val maxBinaryMessageSize: DataSize,
        val maxTextMessageSize: DataSize,
        val idleTimeout: Duration,
        val sendTimeLimit: Duration,
        val sendBufferSize: DataSize,
    )

    data class ElevenLabsProperties(
        val apiKey: String,
        val endpoint: URI,
        val connectTimeout: Duration,
        val finalDrainTimeout: Duration,
        val vadSilenceThreshold: Duration,
        val vadThreshold: Double,
    )
}
