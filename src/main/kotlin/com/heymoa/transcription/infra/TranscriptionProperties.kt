package com.heymoa.transcription.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize
import java.time.Duration

@ConfigurationProperties(prefix = "transcription")
data class TranscriptionProperties(
    val readyTimeout: Duration,
    val websocket: WebSocketProperties,
) {
    data class WebSocketProperties(
        val maxBinaryMessageSize: DataSize,
        val maxTextMessageSize: DataSize,
        val idleTimeout: Duration,
        val sendTimeLimit: Duration,
        val sendBufferSize: DataSize,
    )
}
