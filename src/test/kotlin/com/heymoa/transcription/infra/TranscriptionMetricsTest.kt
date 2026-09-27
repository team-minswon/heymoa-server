package com.heymoa.transcription.infra

import com.heymoa.note.domain.RecordingSeal
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.Timer
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * **선언을 되읽는 테스트가 아닙니다.** 지키는 것은 "커스텀 계측이 OTel로 나가는 레지스트리에
 * 실린다"는 결과이고, 그것이 깨지는 방식은 하나입니다 — 누군가 `MeterRegistry`를 생성자로
 * 주입받도록 되돌리는 것. 그러면 계측은 Spring이 만든 자식 레지스트리에만 남고
 * `Metrics.globalRegistry`에는 나타나지 않아 이 테스트가 빨개집니다.
 *
 * 프로덕션에서 실제로 그 상태였고, 트레이스·로그가 멀쩡해서 열흘 동안 아무도 몰랐습니다
 * (APP-405). 컴파일도 기동도 성공하므로 이 자리가 아니면 잡을 곳이 없습니다.
 *
 * `AgentChatMetrics`는 같은 규약을 따르되 생성자가 executor를 요구해 여기서 함께 세우지
 * 않습니다. 규약을 어기면 둘 다 같은 방식으로 죽으므로, 이 하나가 그 규약의 감시자입니다.
 */
class TranscriptionMetricsTest :
    DescribeSpec({
        describe("TranscriptionMetrics") {
            it("계측을 globalRegistry에 등록해 OTel 브릿지가 가져갈 수 있게 한다") {
                // globalRegistry에 붙인 자식은 부모에 만들어진 meter를 그대로 받습니다.
                // OTel agent의 OpenTelemetryMeterRegistry가 붙는 자리와 같은 자리입니다.
                val exported = SimpleMeterRegistry()
                Metrics.addRegistry(exported)
                try {
                    TranscriptionMetrics().providerConnectSucceeded()

                    exported.find("transcription.provider.connect.success").counter() shouldNotBe null
                } finally {
                    // 전역 상태라 반드시 되돌립니다. 안 되돌리면 이후 테스트의 계측까지 이 인스턴스에
                    // 쌓이고, 컨텍스트가 여러 벌 뜨는 이 레포에서는 그 누수가 조용히 커집니다.
                    Metrics.removeRegistry(exported)
                }
            }

            // td:44 에서 세션 하나가 완료됐는데 「세션 완료」가 0 이었다. 계열이 1 로 태어나면 increase() 가 그 첫 증가를 못 센다.
            // 태스크가 뜰 때마다 되풀이되므로 봉인·중단·유실처럼 드문 것일수록 늘 적게 보인다
            it("만들어지자마자 셀 수 있는 태그 조합을 전부 0 으로 등록한다") {
                // 앞선 테스트가 이미 만든 계열이 있으면 등록 없이도 통과한다. 게이지는 정적 필드가 한 번만 붙이므로 남긴다
                Metrics.globalRegistry.meters
                    .filter { it.id.name.startsWith("transcription.") && (it is Counter || it is Timer) }
                    .forEach(Metrics.globalRegistry::remove)
                MeterCapture().use { meters ->
                    TranscriptionMetrics()

                    val reattachReasons = ReconnectReason.entries.filter {
                        it != ReconnectReason.INITIAL
                    }.map { it.wire }
                    val counters = listOf(
                        "transcription.session.completed" to null,
                        "transcription.audio.lost" to null,
                        "transcription.transcript.failed" to null,
                        "transcription.provider.connect.success" to null,
                        "transcription.provider.connect.failure" to null,
                        "transcription.provider.reconnect.success" to null,
                        "transcription.provider.reconnect.failure" to null,
                        "transcription.audio.object.failure" to null,
                        "transcription.audio.object.stored" to null,
                        "transcription.audio.object.bytes" to null,
                        "transcription.audio.bytes" to null,
                        "transcription.audio.estimated_cost_usd" to null,
                    ) +
                        TranscriptionSessionEndReason.entries.map {
                            "transcription.session.interrupted" to ("reason" to it.name)
                        } +
                        RecordingSeal.entries.map { "transcription.session.sealed" to ("seal" to it.name) } +
                        TranscriptGap.Kind.entries.map {
                            "transcription.gap.duration" to ("kind" to it.name.lowercase())
                        }
                    val timers = listOf(
                        "transcription.final.latency" to null,
                        "transcription.session.duration" to ("result" to "completed"),
                        "transcription.session.duration" to ("result" to "interrupted"),
                    ) +
                        reattachReasons.map { "transcription.reattach.gap" to ("reason" to it) } +
                        reattachReasons.map { "transcription.reattach.duration" to ("reason" to it) }

                    counters.forEach { (name, tag) ->
                        val found = meters.registry.find(name).let {
                            if (tag ==
                                null
                            ) {
                                it
                            } else {
                                it.tag(tag.first, tag.second)
                            }
                        }
                        withClue("$name $tag") { found.counter()?.count() shouldBe 0.0 }
                    }
                    timers.forEach { (name, tag) ->
                        val found = meters.registry.find(name).let {
                            if (tag ==
                                null
                            ) {
                                it
                            } else {
                                it.tag(tag.first, tag.second)
                            }
                        }
                        withClue("$name $tag") { found.timer()?.count() shouldBe 0L }
                    }
                }
            }

            // 업체를 ElevenLabs 에서 Soniox 로 바꾼 뒤에도 옛 단가($0.0065/분)로 세어 비용이 3배로 보였다
            it("받은 소리 1분의 예상 비용은 Soniox 실시간 단가 시간당 0.12달러의 1/60 이다") {
                MeterCapture().use { meters ->
                    TranscriptionMetrics().audioReceived(48_000 * 60)

                    meters.counter("transcription.audio.estimated_cost_usd") shouldBe (0.002 plusOrMinus 1e-9)
                }
            }

            it("트랜잭션 안의 봉인은 커밋된 뒤에만 세고 롤백되면 세지 않는다") {
                MeterCapture().use { meters ->
                    fun inTransaction(status: Int) {
                        TransactionSynchronizationManager.initSynchronization()
                        try {
                            TranscriptionMetrics().sessionSealed(RecordingSeal.TRUNCATED, lostMs = 500)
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
        }
    })
