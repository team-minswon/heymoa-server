package com.heymoa.transcription.infra

import com.heymoa.common.infra.TestTraffic
import com.heymoa.common.infra.Traffic
import com.heymoa.common.infra.persistence.afterCommit
import com.heymoa.project.application.ProjectRepository
import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.HandoverSplice
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@Component
class TranscriptionMetrics(
    private val testTraffic: TestTraffic = TestTraffic.NONE,
    private val projects: ProjectRepository? = null,
) {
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

    // 카운터의 셀 수 있는 태그 조합마다 0 을 더해 둔다 (APP-716). 계열이 첫 증가에서 1 로 태어나면 Prometheus increase() 가
    // 그 증가를 못 센다 — 태스크가 뜰 때마다 되풀이되어 봉인·중단·유실처럼 드문 사건일수록 늘 적게 보인다. 만들기만 하면 안 된다:
    // OTel 브릿지는 add 할 때 계열을 낸다. 타이머는 표본 없이 계열을 못 내므로 SLO 비율은 카운터(reattach.completed)로 본다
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

    /** 두 스트림 겹치기(APP-728)에서 옛 스트림을 잘랐다. [published] 는 자른 자리를 세션 행에 남겼나. */
    fun handoverCut(cause: HandoverCutCause, published: Boolean, amount: Double = 1.0) = registry
        .counter("transcription.handover.cut", "cause", cause.wire, "published", published.toString())
        .increment(amount)

    /** 넘겨받은 스트림을 이었다. 자른 자리를 모르고 이었으면 [rule] 이 null(`none`)이다. */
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

    /** 이 프로젝트의 회의에서 난 지표의 `traffic`. 시험 워크스페이스가 없으면 프로젝트를 안 읽는다. 트랜잭션 안에서 부른다. */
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

    /** 녹음 세션이 완료 없이 닫혔다. 세션마다 한 번, 닫은 쪽이 센다. 트랜잭션 안이면 커밋된 뒤에 센다. */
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

    /** 브라우저가 알린 재부착 끊김 — 알아챈 뒤 새 connect 를 시작하기까지. 서버가 옮기라고 한 재부착은 거의 0 이다. */
    fun reattachGap(reason: ReconnectReason, gap: Duration, traffic: Traffic) =
        registry.timer("transcription.reattach.gap", "reason", reason.wire, "traffic", traffic.wire).record(gap)

    /**
     * 사용자가 겪은 재부착 — [reattachGap] 에 이 서버에서 새 소켓이 열린 뒤 connected 를 넘기기까지를 더한 것. 새 소켓의
     * TCP·TLS·업그레이드 왕복과 connected 가 아웃바운드 줄을 지나 브라우저에 닿기까지는 빠진다(과소 추정).
     */
    fun reattachDuration(reason: ReconnectReason, duration: Duration, traffic: Traffic) {
        registry.timer("transcription.reattach.duration", "reason", reason.wire, "traffic", traffic.wire)
            .record(duration)
        reattachCompleted(reason.wire, if (duration <= REATTACH_SLO) SLO_MET else SLO_MISSED, traffic).increment()
    }

    /**
     * 30초 창이 끝나도록 다시 붙지 못해 워치독이 닫은 세션 하나(APP-877). `reattach.completed` 의 분모에 missed 로 들어간다.
     * `reason=abandoned` 는 브라우저가 보내는 값이 아니라 [ReconnectReason] 에 없다. 트랜잭션 안이면 커밋된 뒤에 센다.
     */
    fun reattachAbandoned(traffic: Traffic) =
        afterCommit { reattachCompleted(ABANDONED, SLO_MISSED, traffic).increment() }

    /** 업체가 못 들은 구간이 새로 늘어난 만큼. 밀리초 누적이다. */
    fun transcriptGap(kind: TranscriptGap.Kind, ms: Long, traffic: Traffic) {
        if (ms <= 0) return
        gap(kind.name.lowercase(), traffic).increment(ms.toDouble())
    }

    /**
     * 서버가 받은 글자를 확정 전에 버렸다(APP-877). 길이는 그 발화의 시간이다. 행(`transcript_gaps`)은 만들지 않고
     * `gap.duration` 의 `kind` 라벨로만 센다 — 글자 보존 SLI 의 분자가 한 지표에 모이게 한다.
     */
    fun droppedText(kind: DroppedText, ms: Long, traffic: Traffic) {
        if (ms <= 0) return
        gap(kind.wire, traffic).increment(ms.toDouble())
    }

    /** `gap.duration` 의 `kind` 중 [TranscriptGap.Kind](영속·응답에 쓰임)에 없는 값. 지표 라벨에만 있다. */
    enum class DroppedText {
        /** DB 에 못 닿아 줄에 쌓인 발화가 상한을 넘어 버려졌다. */
        QUEUE_OVERFLOW,

        /** 발화 끝 표시에서 낼 발화 없이 확정 전 말만 버려졌다. */
        DISCARDED_PARTIAL,
        ;

        val wire: String get() = name.lowercase()
    }

    /**
     * 세션 하나의 첫 봉인. [cause] 가 `seal`·`cause` 태그를 정한다. [lostMs] 는 서버가 받았는데(번호가 매겨졌거나
     * 전사됐는데) 봉인 때 S3 에 없는 소리(밀리초)다.
     * 커밋된 뒤에만 센다 — 봉인은 잠금 트랜잭션 안에서 판정되고 롤백되면 다음 봉인이 다시 판정한다.
     */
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

    /** 같은 회의의 겹친 갈래는 하나로 셉니다. 식별자는 지표 태그에 내보내지 않습니다. */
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

        /** SLO 「재연결 ≤3초」(PRO-51 observability). */
        private val REATTACH_SLO: Duration = Duration.ofSeconds(3)
        private const val SLO_MET = "met"
        private const val SLO_MISSED = "missed"
        private const val ABANDONED = "abandoned"

        /**
         * 받은 바이트를 녹음 시간으로 바꾸는 값. 녹음 계약에서 계산한다 — 24kHz 시절 48,000 을 박아 둔 채
         * 16kHz 로 바뀌어 비용이 2/3 로 나왔다 (APP-779)
         */
        private const val PCM_BYTES_PER_SECOND =
            CaptureContract.SAMPLE_RATE * CaptureContract.CHANNEL_COUNT * CaptureContract.BYTES_PER_SAMPLE
        private const val BYTES_PER_MINUTE = PCM_BYTES_PER_SECOND * 60L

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
