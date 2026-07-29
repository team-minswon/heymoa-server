package com.heymoa.transcription.infra

import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class TranscriptionMetrics(private val registry: MeterRegistry) {
    fun providerConnectSucceeded() = registry.counter("transcription.provider.connect.success").increment()

    fun providerConnectFailed() = registry.counter("transcription.provider.connect.failure").increment()

    fun sessionCompleted(duration: Duration) {
        registry.counter("transcription.session.completed").increment()
        registry.timer("transcription.session.duration", "result", "completed").record(duration)
    }

    fun sessionInterrupted(reason: TranscriptionSessionEndReason, duration: Duration) {
        registry.counter("transcription.session.interrupted", "reason", reason.name).increment()
        registry.timer("transcription.session.duration", "result", "interrupted").record(duration)
    }

    fun commit() = registry.counter("transcription.commit").increment()

    fun transcriptEmpty() = registry.counter("transcription.transcript.empty").increment()

    fun transcriptFailed() = registry.counter("transcription.transcript.failed").increment()

    fun stopDrainTimeout() = registry.counter("transcription.stop.drain.timeout").increment()

    fun audioReceived(bytes: Int) {
        registry.counter("transcription.audio.bytes").increment(bytes.toDouble())
        registry.counter("transcription.audio.estimated_cost_usd")
            .increment(bytes / BYTES_PER_MINUTE.toDouble() * ELEVENLABS_AUDIO_USD_PER_MINUTE)
    }

    fun providerReconnectSucceeded() = registry.counter("transcription.provider.reconnect.success").increment()

    fun providerReconnectFailed() = registry.counter("transcription.provider.reconnect.failure").increment()

    fun providerReady(duration: Duration) = registry.timer("transcription.provider.ready").record(duration)

    fun firstPartial(duration: Duration) = registry.timer("transcription.partial.first").record(duration)

    fun completedLatency(duration: Duration) = registry.timer("transcription.completed.latency").record(duration)

    companion object {
        private const val PCM_BYTES_PER_SECOND = 48_000L
        private const val BYTES_PER_MINUTE = PCM_BYTES_PER_SECOND * 60
        private const val ELEVENLABS_AUDIO_USD_PER_MINUTE = 0.0065
    }
}
