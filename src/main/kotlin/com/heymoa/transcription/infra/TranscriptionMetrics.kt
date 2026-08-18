package com.heymoa.transcription.infra

import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class TranscriptionMetrics {
    /**
     * **주입받은 `MeterRegistry` 빈이 아니라 `Metrics.globalRegistry`입니다 (APP-405).**
     *
     * OTel Java agent의 Micrometer 브릿지는 `OpenTelemetryMeterRegistry`를 globalRegistry에
     * 붙입니다. Spring이 만드는 레지스트리 빈은 그 globalRegistry의 **자식**이고, 합성은
     * 부모→자식 한 방향이라 자식에 기록한 계측은 위로 올라가지 않습니다. 이 클래스의 15개
     * 계측이 그렇게 프로세스 메모리에서 끝나 **프로덕션 Prometheus에 한 건도 도달하지
     * 않았습니다** — 트레이스·로그는 멀쩡해서 열흘 동안 드러나지 않았습니다.
     *
     * 게다가 이 레포에는 레지스트리 구현 의존성이 없어 그 빈은 `SimpleMeterRegistry`입니다.
     * 내보낼 곳이 아예 없는 레지스트리라 실패조차 남지 않습니다.
     *
     * 짝이 되는 설정은 `deploy/app/compose.yml`의 `OTEL_INSTRUMENTATION_MICROMETER_ENABLED`이고
     * 기본값이 false입니다. **둘 중 하나만 있으면 여전히 0입니다.**
     */
    private val registry = Metrics.globalRegistry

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

    /** S3 에 내구 저장된 소리 (APP-416). 이 값과 `transcription.audio.bytes` 의 차이가 잃은 소리다. */
    fun audioObjectStored(bytes: Int) {
        registry.counter("transcription.audio.object.stored").increment()
        registry.counter("transcription.audio.object.bytes").increment(bytes.toDouble())
    }

    /** 적재에 실패했다. 전사는 계속되지만 그 구간의 소리가 없다. */
    fun audioObjectFailed() = registry.counter("transcription.audio.object.failure").increment()

    /** 버퍼 상한에 걸려 버린 조각. 그 자리가 `UPLOAD` 공백이 된다. */
    fun audioChunksDropped(chunks: Int) =
        registry.counter("transcription.audio.chunk.dropped").increment(chunks.toDouble())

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
