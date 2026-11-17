package com.heymoa.transcription.application

import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.domain.HandoverSplice
import com.heymoa.transcription.domain.TranscriptGap
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Meter
import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/** `MeterRegistry` 를 생성자로 주입받게 되돌리면 계측이 Spring 의 자식 레지스트리에만 남아 OTel 로 안 나가므로, 그 결과를 지킵니다. */
class TranscriptionMetricsTest :
    DescribeSpec({
        describe("TranscriptionMetrics") {
            it("겹친 DEGRADED 갈래는 회의 하나로 세고 마지막 복구나 종료에서 빠진다") {
                MeterCapture().use { meters ->
                    val metrics = TranscriptionMetrics()
                    val name = TranscriptionMetrics.DEGRADED_MEETING_COUNT
                    val before = meters.gauge(name)
                    val first = Any()
                    val overlapping = Any()
                    val otherMeeting = Any()
                    try {
                        metrics.providerDegraded(first, "MEETING-A")
                        metrics.providerDegraded(first, "MEETING-A")
                        metrics.providerDegraded(overlapping, "MEETING-A")
                        metrics.providerDegraded(otherMeeting, "MEETING-B")
                        meters.gauge(name) shouldBe before + 2
                        metrics.providerRecoveredOrClosed(first)
                        metrics.providerRecoveredOrClosed(first)
                        meters.gauge(name) shouldBe before + 2
                        metrics.providerRecoveredOrClosed(overlapping)
                        meters.gauge(name) shouldBe before + 1
                        metrics.providerRecoveredOrClosed(otherMeeting)
                        meters.gauge(name) shouldBe before
                        meters.registry.find(name).gauge()!!.id.tags shouldBe emptyList()
                    } finally {
                        listOf(first, overlapping, otherMeeting).forEach(metrics::providerRecoveredOrClosed)
                    }
                }
            }
            it("계측을 globalRegistry에 등록해 OTel 브릿지가 가져갈 수 있게 한다") {
                val exported = SimpleMeterRegistry()
                Metrics.addRegistry(exported)
                try {
                    TranscriptionMetrics().providerConnectSucceeded()

                    exported.find("transcription.provider.connect.success").counter() shouldNotBe null
                } finally {
                    Metrics.removeRegistry(exported)
                }
            }

            it("만들어지자마자 셀 수 있는 카운터 태그 조합마다 0 을 더해 계열을 내보낸다") {
                val added = ConcurrentHashMap.newKeySet<Meter.Id>()
                val exported = object : SimpleMeterRegistry() {
                    override fun newCounter(id: Meter.Id): Counter {
                        val counter = super.newCounter(id)
                        return object : Counter by counter {
                            override fun increment(amount: Double) {
                                added += id
                                counter.increment(amount)
                            }
                        }
                    }
                }
                Metrics.addRegistry(exported)
                try {
                    TranscriptionMetrics()

                    val expected = listOf<Pair<String, Map<String, String>>>(
                        "transcription.transcript.failed" to emptyMap(),
                        "transcription.provider.connect.success" to emptyMap(),
                        "transcription.provider.connect.failure" to emptyMap(),
                        "transcription.provider.reconnect.success" to emptyMap(),
                        "transcription.provider.reconnect.failure" to emptyMap(),
                        "transcription.audio.object.failure" to emptyMap(),
                        "transcription.audio.object.stored" to emptyMap(),
                        "transcription.audio.object.bytes" to emptyMap(),
                        "transcription.audio.bytes" to emptyMap(),
                        "transcription.audio.estimated_cost_usd" to emptyMap(),
                    ) +
                        listOf("test", "user").flatMap { traffic ->
                            listOf("transcription.session.completed" to mapOf("traffic" to traffic)) +
                                TranscriptionSessionEndReason.entries.map {
                                    "transcription.session.interrupted" to
                                        mapOf("reason" to it.name, "traffic" to traffic)
                                } +
                                SealCause.entries.map {
                                    "transcription.session.sealed" to
                                        mapOf("seal" to it.seal.name, "cause" to it.wire, "traffic" to traffic)
                                } +
                                ("transcription.audio.lost" to mapOf("traffic" to traffic)) +
                                TranscriptGap.Kind.entries.map {
                                    "transcription.gap.duration" to
                                        mapOf("kind" to it.name.lowercase(), "traffic" to traffic)
                                } +
                                TranscriptionMetrics.DroppedText.entries.map {
                                    "transcription.gap.duration" to mapOf("kind" to it.wire, "traffic" to traffic)
                                } +
                                ReconnectReason.entries.filter { it != ReconnectReason.INITIAL }.flatMap { reason ->
                                    listOf("met", "missed").map {
                                        "transcription.reattach.completed" to
                                            mapOf("reason" to reason.wire, "slo" to it, "traffic" to traffic)
                                    }
                                } +
                                (
                                    "transcription.reattach.completed" to
                                        mapOf("reason" to "abandoned", "slo" to "missed", "traffic" to traffic)
                                    )
                        } +
                        HandoverCutCause.entries.flatMap { cause ->
                            listOf("true", "false").map {
                                "transcription.handover.cut" to mapOf("cause" to cause.wire, "published" to it)
                            }
                        } +
                        (HandoverSplice.Rule.entries.map { it.name.lowercase() } + "none").flatMap { rule ->
                            listOf("true", "false").map {
                                "transcription.handover.splice" to mapOf("rule" to rule, "forced" to it)
                            }
                        }

                    expected.forEach { (name, tags) ->
                        val primed = added.any { id -> id.name == name && tags.all { (k, v) -> id.getTag(k) == v } }
                        withClue("$name $tags") { primed shouldBe true }
                        exported.find(name).tags(*tags.flatMap { listOf(it.key, it.value) }.toTypedArray()).counters()
                            .sumOf { counter -> counter.count() } shouldBe 0.0
                    }
                } finally {
                    Metrics.removeRegistry(exported)
                }
            }

            it("버려진 발화는 gap.duration 의 새 kind 로, 포기한 재연결은 reattach.completed 의 missed 로 센다") {
                MeterCapture().use { meters ->
                    val metrics = TranscriptionMetrics()

                    metrics.droppedText(TranscriptionMetrics.DroppedText.QUEUE_OVERFLOW, 1_500, Traffic.USER)
                    metrics.droppedText(TranscriptionMetrics.DroppedText.DISCARDED_PARTIAL, 400, Traffic.USER)
                    metrics.droppedText(TranscriptionMetrics.DroppedText.DISCARDED_PARTIAL, 0, Traffic.USER)
                    metrics.reattachAbandoned(Traffic.USER)

                    meters.counter("transcription.gap.duration", "kind", "queue_overflow", "traffic", "user") shouldBe
                        1_500.0
                    meters.counter(
                        "transcription.gap.duration",
                        "kind",
                        "discarded_partial",
                        "traffic",
                        "user",
                    ) shouldBe
                        400.0
                    meters.counter(
                        "transcription.reattach.completed",
                        "reason",
                        "abandoned",
                        "slo",
                        "missed",
                        "traffic",
                        "user",
                    ) shouldBe 1.0
                    meters.counter("transcription.reattach.completed", "slo", "met") shouldBe 0.0
                }
            }

            it("받은 소리 1분의 예상 비용은 Soniox 실시간 단가 시간당 0.12달러의 1/60 이다") {
                MeterCapture().use { meters ->
                    TranscriptionMetrics().audioReceived(1_920_000)

                    meters.counter("transcription.audio.estimated_cost_usd") shouldBe (0.002 plusOrMinus 1e-9)
                }
            }

            it("트랜잭션 안의 봉인은 커밋된 뒤에만 세고 롤백되면 세지 않는다") {
                MeterCapture().use { meters ->
                    fun inTransaction(status: Int) {
                        TransactionSynchronizationManager.initSynchronization()
                        try {
                            TranscriptionMetrics().sessionSealed(SealCause.ABANDONED, lostMs = 500, Traffic.USER)
                            meters.counter("transcription.session.sealed", "seal", "TRUNCATED") shouldBe 0.0
                            TransactionSynchronizationManager.getSynchronizations().forEach {
                                it.afterCompletion(status)
                            }
                            if (status == TransactionSynchronization.STATUS_COMMITTED) {
                                TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCommit() }
                            }
                        } finally {
                            TransactionSynchronizationManager.clearSynchronization()
                        }
                    }

                    inTransaction(TransactionSynchronization.STATUS_ROLLED_BACK)
                    meters.counter("transcription.session.sealed", "seal", "TRUNCATED") shouldBe 0.0

                    inTransaction(TransactionSynchronization.STATUS_COMMITTED)
                    meters.counter("transcription.session.sealed", "seal", "TRUNCATED") shouldBe 1.0
                    meters.counter("transcription.audio.lost") shouldBe 500.0
                }
            }

            it("프로젝트의 워크스페이스가 시험 목록에 있으면 test, 아니면 user 다") {
                val projects = mockk<ProjectReader> {
                    every { findById("P-TEST") } returns mockk { every { workspaceId } returns "W-TEST" }
                    every { findById("P-USER") } returns mockk { every { workspaceId } returns "W-USER" }
                    every { findById("P-GONE") } returns null
                }
                val metrics = TranscriptionMetrics(TestTraffic(setOf("W-TEST")), projects)

                metrics.trafficOf("P-TEST") shouldBe Traffic.TEST
                metrics.trafficOf("P-USER") shouldBe Traffic.USER
                metrics.trafficOf("P-GONE") shouldBe Traffic.USER
            }

            it("시험 워크스페이스가 비어 있으면 프로젝트를 읽지 않고 user 다") {
                val projects = mockk<ProjectReader>()

                TranscriptionMetrics(TestTraffic(emptySet()), projects).trafficOf("P") shouldBe Traffic.USER

                verify(exactly = 0) { projects.findById(any()) }
            }

            it("사용자 SLI 를 먹이는 계측은 모두 traffic 태그를 단다") {
                MeterCapture().use { meters ->
                    val metrics = TranscriptionMetrics()
                    val test = Traffic.TEST

                    metrics.sessionCompleted(Duration.ofSeconds(1), test)
                    metrics.sessionInterrupted(
                        TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT,
                        Duration.ofSeconds(1),
                        test,
                    )
                    metrics.sessionSealed(SealCause.STOP_INCOMPLETE, lostMs = 300, test)
                    metrics.transcriptGap(TranscriptGap.Kind.NOT_SENT, 100, test)
                    metrics.reattachGap(ReconnectReason.SOCKET_CLOSED, Duration.ofMillis(100), test)
                    metrics.reattachDuration(ReconnectReason.SOCKET_CLOSED, Duration.ofMillis(200), test)

                    listOf(
                        meters.counter("transcription.session.completed", "traffic", "test"),
                        meters.timerCount("transcription.session.duration", "result", "completed", "traffic", "test")
                            .toDouble(),
                        meters.counter(
                            "transcription.session.interrupted",
                            "reason",
                            "HEARTBEAT_TIMEOUT",
                            "traffic",
                            "test",
                        ),
                        meters.timerCount("transcription.session.duration", "result", "interrupted", "traffic", "test")
                            .toDouble(),
                        meters.counter(
                            "transcription.session.sealed",
                            "seal",
                            "TRUNCATED",
                            "cause",
                            "stop_incomplete",
                            "traffic",
                            "test",
                        ),
                        meters.counter("transcription.audio.lost", "traffic", "test") / 300,
                        meters.counter("transcription.gap.duration", "kind", "not_sent", "traffic", "test") / 100,
                        meters.timerCount("transcription.reattach.gap", "reason", "socket_closed", "traffic", "test")
                            .toDouble(),
                        meters.timerCount(
                            "transcription.reattach.duration",
                            "reason",
                            "socket_closed",
                            "traffic",
                            "test",
                        )
                            .toDouble(),
                        meters.counter(
                            "transcription.reattach.completed",
                            "reason",
                            "socket_closed",
                            "traffic",
                            "test",
                        ),
                    ) shouldBe List(10) { 1.0 }
                    meters.counter("transcription.session.completed", "traffic", "user") shouldBe 0.0
                }
            }

            it("트랜잭션 안의 중단은 커밋된 뒤에만 센다") {
                MeterCapture().use { meters ->
                    TransactionSynchronizationManager.initSynchronization()
                    try {
                        TranscriptionMetrics().sessionInterrupted(
                            TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT,
                            Duration.ofSeconds(1),
                            Traffic.USER,
                        )
                        meters.counter("transcription.session.interrupted", "reason", "HEARTBEAT_TIMEOUT") shouldBe 0.0
                        TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCommit() }
                    } finally {
                        TransactionSynchronizationManager.clearSynchronization()
                    }
                    meters.counter("transcription.session.interrupted", "reason", "HEARTBEAT_TIMEOUT") shouldBe 1.0
                }
            }
        }
    })
