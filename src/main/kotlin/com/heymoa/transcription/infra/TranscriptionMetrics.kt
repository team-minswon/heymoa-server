package com.heymoa.transcription.infra

import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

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

    fun transcriptFailed() = registry.counter("transcription.transcript.failed").increment()

    fun audioReceived(bytes: Int) {
        registry.counter("transcription.audio.bytes").increment(bytes.toDouble())
        registry.counter("transcription.audio.estimated_cost_usd")
            .increment(bytes / BYTES_PER_MINUTE.toDouble() * SONIOX_REALTIME_USD_PER_MINUTE)
    }

    /** S3 에 내구 저장된 소리 (APP-416). 이 값과 `transcription.audio.bytes` 의 차이가 잃은 소리다. */
    fun audioObjectStored(bytes: Int) {
        registry.counter("transcription.audio.object.stored").increment()
        registry.counter("transcription.audio.object.bytes").increment(bytes.toDouble())
    }

    /** 적재에 실패했다. 전사는 계속되지만 그 구간의 소리가 없다. */
    fun audioObjectFailed() = registry.counter("transcription.audio.object.failure").increment()

    fun providerReconnectSucceeded() = registry.counter("transcription.provider.reconnect.success").increment()

    fun providerReconnectFailed() = registry.counter("transcription.provider.reconnect.failure").increment()

    /** 발화 끝 소리가 서버에 들어온 뒤 그 발화가 확정 행으로 저장되기까지. */
    fun finalLatency(duration: Duration) = registry.timer("transcription.final.latency").record(duration)

    /** 브라우저가 알린 재부착 끊김. [reason] 은 `ReconnectReason` 의 전선 값이다. */
    fun reattachGap(reason: String, gap: Duration) =
        registry.timer("transcription.reattach.gap", "reason", reason).record(gap)

    /** 업체가 못 들은 구간이 새로 늘어난 만큼. 밀리초 누적이다. */
    fun transcriptGap(kind: TranscriptGap.Kind, ms: Long) {
        if (ms <= 0) return
        registry.counter("transcription.gap.duration", "kind", kind.name.lowercase()).increment(ms.toDouble())
    }

    /**
     * 세션 하나의 첫 봉인. [lostMs] 는 브라우저가 번호를 매겨 보냈는데 S3 에 없는 소리(밀리초)다. 커밋된 뒤에만 센다 —
     * 봉인은 잠금 트랜잭션 안에서 판정되고 롤백되면 다음 봉인이 다시 판정한다.
     */
    fun sessionSealed(seal: RecordingSeal, lostMs: Long) = afterCommit {
        registry.counter("transcription.session.sealed", "seal", seal.name).increment()
        if (lostMs > 0) registry.counter("transcription.audio.lost").increment(lostMs.toDouble())
    }

    /** 봉인 뒤 늦게 들어온 행이 메운 소리(밀리초). `audio.lost - audio.recovered` 가 끝내 잃은 소리다. */
    fun audioRecovered(ms: Long) = afterCommit {
        if (ms > 0) registry.counter("transcription.audio.recovered").increment(ms.toDouble())
    }

    fun providerStreamOpened() = OPEN_PROVIDER_STREAMS.incrementAndGet()

    fun providerStreamClosed() = OPEN_PROVIDER_STREAMS.decrementAndGet()

    private fun afterCommit(record: () -> Unit) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            record()
            return
        }
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = record()
            },
        )
    }

    companion object {
        private const val PCM_BYTES_PER_SECOND = 48_000L
        private const val BYTES_PER_MINUTE = PCM_BYTES_PER_SECOND * 60

        /** Soniox 실시간 시간당 $0.12. */
        private const val SONIOX_REALTIME_USD_PER_MINUTE = 0.12 / 60

        /**
         * 이 프로세스가 연 업체 스트림. 인스턴스 합이 동시 Soniox 스트림이고 업체 한도(D-19)와 견준다. 빈마다가 아니라 프로세스에
         * 하나다 — 레지스트리가 프로세스 전역이고, 게이지는 약한 참조라 정적 필드로 붙들어야 GC 뒤에도 값이 남는다.
         */
        private val OPEN_PROVIDER_STREAMS = AtomicInteger().also {
            Metrics.globalRegistry.gauge("transcription.session.active", it)
        }
    }
}
