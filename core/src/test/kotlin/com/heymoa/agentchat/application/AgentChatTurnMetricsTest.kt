package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.TurnObservation
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.shared.application.Traffic
import com.heymoa.support.metrics.MeterCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.micrometer.core.instrument.Metrics
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class AgentChatTurnMetricsTest :
    DescribeSpec({
        val created = Instant.parse("2026-10-05T00:00:00Z")
        val completed = AgentChatTurnStatus.COMPLETED

        fun metrics(now: Instant = created) = AgentChatTurnMetrics(Clock.fixed(now, ZoneOffset.UTC))

        it("새 시리즈를 첫 사건 전에 0 으로 낸다") {
            metrics()

            val registry = Metrics.globalRegistry
            registry.find("agentchat.turn.first_content").tag("outcome", "cancelled").timers().size shouldBe 2
            registry.find("agentchat.turn.content_missed").tag("kind", "first_body").counters().isNotEmpty() shouldBe
                true
            registry.find("agentchat.watchdog.timed_out").tag("reason", "stream_unread").counter() shouldNotBe null
            registry.find("agentchat.stream.attach").counters().size shouldBe 3
            registry.find("agentchat.turn.active").gauges().size shouldBe 2
            registry.find("agentchat.watchdog.last_tick_seconds").gauge() shouldNotBe null
        }

        it("모두 잰 턴은 세 타이머에 넣고 못 잰 턴은 content_missed 로 센다") {
            val m = metrics()
            val timings = TurnObservation.Timings(
                created.plusSeconds(3),
                created.plusSeconds(4),
                created.plusSeconds(9),
                false,
            )
            MeterCapture().use { meters ->
                m.contentObserved("completed", completed, Traffic.USER, created, timings, created.plusSeconds(12))
                m.contentObserved(
                    "cancelled",
                    AgentChatTurnStatus.CANCELLED,
                    Traffic.USER,
                    created,
                    TurnObservation.Timings(null, null, null, false),
                    created.plusSeconds(1),
                )

                meters.timerTotalMs("agentchat.turn.first_content", "outcome", "completed") shouldBe 3000.0
                meters.timerTotalMs("agentchat.turn.first_body", "outcome", "completed") shouldBe 4000.0
                meters.timerTotalMs("agentchat.turn.terminal_gap", "outcome", "completed") shouldBe 3000.0
                meters.counter("agentchat.turn.content_missed", "outcome", "completed") shouldBe 0.0
                meters.counter("agentchat.turn.content_missed", "outcome", "cancelled") shouldBe 3.0
                meters.timerCount("agentchat.turn.first_content", "outcome", "cancelled") shouldBe 0
            }
        }

        it("첫 본문 없이 도구 결과만 있던 턴은 첫 내용만 잰다") {
            val m = metrics()
            val timings = TurnObservation.Timings(created.plusSeconds(2), null, created.plusSeconds(2), false)
            MeterCapture().use { meters ->
                m.contentObserved(
                    "failed",
                    AgentChatTurnStatus.FAILED,
                    Traffic.TEST,
                    created,
                    timings,
                    created.plusSeconds(5),
                )

                meters.timerCount("agentchat.turn.first_content", "outcome", "failed", "traffic", "test") shouldBe 1
                meters.counter("agentchat.turn.content_missed", "kind", "first_body", "outcome", "failed") shouldBe 1.0
                meters.counter("agentchat.turn.content_missed", "kind", "first_content") shouldBe 0.0
            }
        }

        it("승인 대기 정산과 승인 카드가 있던 턴은 재지 않는다") {
            val m = metrics()
            val timings = TurnObservation.Timings(created, created, created, true)
            MeterCapture().use { meters ->
                m.contentObserved("completed", completed, Traffic.USER, created, timings, created)
                m.contentObserved(
                    "waiting_approval",
                    AgentChatTurnStatus.WAITING_APPROVAL,
                    Traffic.USER,
                    created,
                    timings.copy(approvalSeen = false),
                    created,
                )

                meters.timerCount("agentchat.turn.first_content") shouldBe 0
                meters.counter("agentchat.turn.content_missed") shouldBe 0.0
            }
        }

        it("워치독 틱은 활성 턴 수와 틱 시각을 갱신한다") {
            val now = created.plusSeconds(100)
            val m = metrics(created)
            m.lastTickEpochSeconds shouldBe created.epochSecond

            AgentChatTurnMetrics(Clock.fixed(now, ZoneOffset.UTC)).also {
                it.watchdogTicked(3, 1)
                it.activeTurns(AgentChatTurnMetrics.IN_PROGRESS) shouldBe 3
                it.activeTurns(AgentChatTurnMetrics.WAITING_APPROVAL) shouldBe 1
                it.lastTickEpochSeconds shouldBe now.epochSecond
            }
        }
    })
