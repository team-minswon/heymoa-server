package com.heymoa.transcription.application

import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.HandoverSplice
import com.heymoa.transcription.domain.TranscriptGap
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@Component
class TranscriptionMetrics(
    private val testTraffic: TestTraffic = TestTraffic.NONE,
    private val projects: ProjectReader? = null,
) {
    /**
     * 주입받은 `MeterRegistry` 빈이 아니라 `Metrics.globalRegistry` 에 씁니다. OTel Java agent 의 Micrometer 브릿지는 globalRegistry 에
     * 붙고, Spring 의 레지스트리 빈은 그 자식이라 거기 기록한 계측은 위로 올라가지 않습니다. 짝 설정은
     * `deploy/ecs/taskdef.json` 의 `OTEL_INSTRUMENTATION_MICROMETER_ENABLED` 이고, 둘 중 하나만 있으면 0 입니다.
     */
    private val registry = Metrics.globalRegistry

    // 셀 수 있는 태그 조합마다 0 을 더해 둡니다. 계열이 첫 증가에서 1 로 태어나면 Prometheus increase() 가 그 증가를 못 세고,
    // OTel 브릿지는 만들 때가 아니라 add 할 때 계열을 냅니다
    init {
        listOf(
            "transcription.transcript.failed",
            "transcription.audio.bytes",
            "transcription.audio.estimated_cost_usd",
            "transcription.audio.object.stored",
            "transcription.audio.object.bytes",
            "transcription.audio.object.failure",
            "transcription.provider.connect.success",
            "transcription.provider.connect.failure",
            "transcription.provider.reconnect.success",
            "transcription.provider.reconnect.failure",
        ).forEach { registry.counter(it).increment(0.0) }
        Traffic.entries.forEach { traffic ->
            completed(traffic).increment(0.0)
            TranscriptionSessionEndReason.entries.forEach { interrupted(it, traffic).increment(0.0) }
            SealCause.entries.forEach { sealed(it, traffic).increment(0.0) }
            lost(traffic).increment(0.0)
            TranscriptGap.Kind.entries.forEach { gap(it.name.lowercase(), traffic).increment(0.0) }
            DroppedText.entries.forEach { gap(it.wire, traffic).increment(0.0) }
            ReconnectReason.entries.filter { it != ReconnectReason.INITIAL }.forEach { reason ->
                listOf(SLO_MET, SLO_MISSED).forEach { reattachCompleted(reason.wire, it, traffic).increment(0.0) }
            }
            reattachCompleted(ABANDONED, SLO_MISSED, traffic).increment(0.0)
        }
        HandoverCutCause.entries.forEach { cause ->
            listOf(true, false).forEach { handoverCut(cause, it, 0.0) }
        }
        (HandoverSplice.Rule.entries + null).forEach { rule ->
            listOf(true, false).forEach { handoverSpliced(rule, it, 0.0) }
        }
    }

    fun handoverCut(cause: HandoverCutCause, published: Boolean, amount: Double = 1.0) = registry
        .counter("transcription.handover.cut", "cause", cause.wire, "published", published.toString())
        .increment(amount)

    fun handoverSpliced(rule: HandoverSplice.Rule?, forced: Boolean, amount: Double = 1.0) = registry
        .counter(
            "transcription.handover.splice",
            "rule",
            rule?.name?.lowercase() ?: "none",
            "forced",
            forced.toString(),
        )
        .increment(amount)

    fun providerConnectSucceeded() = registry.counter("transcription.provider.connect.success").increment()

    fun providerConnectFailed() = registry.counter("transcription.provider.connect.failure").increment()

    fun trafficOf(projectId: String): Traffic = testTraffic.of { projects?.findById(projectId)?.workspaceId }

    fun sessionCompleted(duration: Duration, traffic: Traffic) {
        completed(traffic).increment()
        registry.timer(
            "transcription.session.duration",
            "result",
            "completed",
            "traffic",
            traffic.wire,
        ).record(duration)
    }

    fun sessionInterrupted(reason: TranscriptionSessionEndReason, duration: Duration, traffic: Traffic) = afterCommit {
        interrupted(reason, traffic).increment()
        registry.timer("transcription.session.duration", "result", "interrupted", "traffic", traffic.wire)
            .record(duration)
    }

    fun transcriptFailed() = registry.counter("transcription.transcript.failed").increment()

    fun audioReceived(bytes: Int) {
        registry.counter("transcription.audio.bytes").increment(bytes.toDouble())
        registry.counter("transcription.audio.estimated_cost_usd")
            .increment(bytes / BYTES_PER_MINUTE.toDouble() * SONIOX_REALTIME_USD_PER_MINUTE)
    }

    fun audioObjectStored(bytes: Int) {
        registry.counter("transcription.audio.object.stored").increment()
        registry.counter("transcription.audio.object.bytes").increment(bytes.toDouble())
    }

    fun audioObjectFailed() = registry.counter("transcription.audio.object.failure").increment()

    fun providerReconnectSucceeded() = registry.counter("transcription.provider.reconnect.success").increment()

    fun providerReconnectFailed() = registry.counter("transcription.provider.reconnect.failure").increment()

    fun finalLatency(duration: Duration) = registry.timer("transcription.final.latency").record(duration)

    fun reattachGap(reason: ReconnectReason, gap: Duration, traffic: Traffic) =
        registry.timer("transcription.reattach.gap", "reason", reason.wire, "traffic", traffic.wire).record(gap)

    fun reattachDuration(reason: ReconnectReason, duration: Duration, traffic: Traffic) {
        registry.timer("transcription.reattach.duration", "reason", reason.wire, "traffic", traffic.wire)
            .record(duration)
        reattachCompleted(reason.wire, if (duration <= REATTACH_SLO) SLO_MET else SLO_MISSED, traffic).increment()
    }

    fun reattachAbandoned(traffic: Traffic) =
        afterCommit { reattachCompleted(ABANDONED, SLO_MISSED, traffic).increment() }

    fun transcriptGap(kind: TranscriptGap.Kind, ms: Long, traffic: Traffic) {
        if (ms <= 0) return
        gap(kind.name.lowercase(), traffic).increment(ms.toDouble())
    }

    fun droppedText(kind: DroppedText, ms: Long, traffic: Traffic) {
        if (ms <= 0) return
        gap(kind.wire, traffic).increment(ms.toDouble())
    }

    enum class DroppedText {
        QUEUE_OVERFLOW,

        DISCARDED_PARTIAL,
        ;

        val wire: String get() = name.lowercase()
    }

    fun sessionSealed(cause: SealCause, lostMs: Long, traffic: Traffic) {
        afterCommit {
            sealed(cause, traffic).increment()
            if (lostMs > 0) lost(traffic).increment(lostMs.toDouble())
        }
    }

    private fun sealed(cause: SealCause, traffic: Traffic) = registry.counter(
        "transcription.session.sealed",
        "seal",
        cause.seal.name,
        "cause",
        cause.wire,
        "traffic",
        traffic.wire,
    )

    private fun lost(traffic: Traffic) = registry.counter("transcription.audio.lost", "traffic", traffic.wire)

    private fun completed(traffic: Traffic) =
        registry.counter("transcription.session.completed", "traffic", traffic.wire)

    private fun interrupted(reason: TranscriptionSessionEndReason, traffic: Traffic) =
        registry.counter("transcription.session.interrupted", "reason", reason.name, "traffic", traffic.wire)

    private fun gap(kind: String, traffic: Traffic) =
        registry.counter("transcription.gap.duration", "kind", kind, "traffic", traffic.wire)

    private fun reattachCompleted(reason: String, slo: String, traffic: Traffic) = registry.counter(
        "transcription.reattach.completed",
        "reason",
        reason,
        "slo",
        slo,
        "traffic",
        traffic.wire,
    )

    fun providerStreamOpened() = OPEN_PROVIDER_STREAMS.incrementAndGet()

    fun providerStreamClosed() = OPEN_PROVIDER_STREAMS.decrementAndGet()

    fun providerDegraded(owner: Any, noteId: String) {
        DEGRADED_MEETINGS[owner] = noteId
    }

    fun providerRecoveredOrClosed(owner: Any) {
        DEGRADED_MEETINGS.remove(owner)
    }

    companion object {
        const val DEGRADED_MEETING_COUNT = "transcription.meeting.degraded"
        private val DEGRADED_MEETINGS = ConcurrentHashMap<Any, String>().also { owners ->
            Metrics.globalRegistry.gauge(DEGRADED_MEETING_COUNT, owners) {
                it.values.toSet().size.toDouble()
            }
        }

        private val REATTACH_SLO: Duration = Duration.ofSeconds(3)
        private const val SLO_MET = "met"
        private const val SLO_MISSED = "missed"
        private const val ABANDONED = "abandoned"

        private const val PCM_BYTES_PER_SECOND =
            CaptureContract.SAMPLE_RATE * CaptureContract.CHANNEL_COUNT * CaptureContract.BYTES_PER_SAMPLE
        private const val BYTES_PER_MINUTE = PCM_BYTES_PER_SECOND * 60L

        /** Soniox 실시간 시간당 $0.12. */
        private const val SONIOX_REALTIME_USD_PER_MINUTE = 0.12 / 60

        /** Micrometer 게이지는 약한 참조라 정적 필드로 붙들어야 GC 뒤에도 값이 남습니다. */
        private val OPEN_PROVIDER_STREAMS = AtomicInteger().also {
            Metrics.globalRegistry.gauge("transcription.session.active", it)
        }
    }
}
