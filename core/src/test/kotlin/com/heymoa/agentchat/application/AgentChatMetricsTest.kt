package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.Settler
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.application.Traffic
import com.heymoa.support.metrics.MeterCapture
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Meter
import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

class AgentChatMetricsTest :
    DescribeSpec({
        val outcomes = listOf(
            AgentChatMetrics.OUTCOME_COMPLETED,
            AgentChatMetrics.OUTCOME_UPSTREAM_ERROR,
            AgentChatMetrics.OUTCOME_CANCELLED,
            AgentChatMetrics.OUTCOME_WAITING_APPROVAL,
            AgentChatMetrics.OUTCOME_FAILED,
            AgentChatMetrics.OUTCOME_SERVICE_RESTARTING,
        )

        fun metrics(testWorkspaceIds: Set<String> = emptySet()) = AgentChatMetrics(TestTraffic(testWorkspaceIds))

        // 채팅 실패는 원값 10건인데 증분은 4건이었다. 계열이 첫 실패에서 태어나 increase() 가 그 실패를 못 센다 (APP-755)
        it("턴 결과 카운터를 결과·traffic 조합마다 0 으로 미리 낸다") {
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
                metrics()

                outcomes.forEach { outcome ->
                    listOf("test", "user").forEach { traffic ->
                        val primed = added.any {
                            it.name == "agentchat.relay.finished" &&
                                it.getTag("outcome") == outcome &&
                                it.getTag("traffic") == traffic
                        }
                        withClue("$outcome $traffic") { primed shouldBe true }
                    }
                }
            } finally {
                Metrics.removeRegistry(exported)
            }
        }

        it("턴 결과와 승인 대기를 traffic 태그로 가른다") {
            MeterCapture().use { meters ->
                val metrics = metrics()

                metrics.relayFinished(
                    AgentChatMetrics.OUTCOME_FAILED,
                    Duration.ofMillis(100),
                    Traffic.TEST,
                    TurnFailureCode.TURN_TIMEOUT,
                    Settler.WATCHDOG,
                )
                metrics.approvalResolved(ToolApprovalStatus.APPROVED, Duration.ofSeconds(1), Traffic.TEST)

                meters.counter("agentchat.relay.finished", "outcome", "failed", "traffic", "test") shouldBe 1.0
                meters.counter(
                    "agentchat.relay.finished",
                    "outcome",
                    "failed",
                    "code",
                    "TURN_TIMEOUT",
                    "settler",
                    "watchdog",
                ) shouldBe 1.0
                meters.counter("agentchat.relay.finished", "settler", "pump") shouldBe 0.0
                meters.timerCount("agentchat.relay.duration", "outcome", "failed", "traffic", "test") shouldBe 1
                meters.timerCount("agentchat.approval.wait", "decision", "APPROVED", "traffic", "test") shouldBe 1
                meters.counter("agentchat.relay.finished", "traffic", "user") shouldBe 0.0
            }
        }

        it("접수 전 거절은 사유별로 세고, 시작 지연은 traffic 별 타이머에 잰다") {
            MeterCapture().use { meters ->
                val metrics = metrics()

                metrics.sendRejected(AgentChatMetrics.REJECTED_AI_BUSY, Traffic.USER)
                metrics.turnStarted(Duration.ofMillis(300), Traffic.USER)

                meters.counter("agentchat.send.rejected", "reason", "ai_busy", "traffic", "user") shouldBe 1.0
                meters.timerCount("agentchat.turn.start_delay", "traffic", "user") shouldBe 1
            }
        }

        it("대화의 워크스페이스가 시험 목록에 있으면 test 다. 목록이 비면 워크스페이스를 찾지 않는다") {
            metrics(setOf("W-TEST")).trafficOf { "W-TEST" } shouldBe Traffic.TEST
            metrics(setOf("W-TEST")).trafficOf { "W-USER" } shouldBe Traffic.USER
            metrics(setOf("W-TEST")).trafficOf { null } shouldBe Traffic.USER
            metrics().trafficOf { error("목록이 비면 부르지 않는다") } shouldBe Traffic.USER
        }
    })
