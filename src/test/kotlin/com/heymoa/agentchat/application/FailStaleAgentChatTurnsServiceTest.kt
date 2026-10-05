package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.infra.AgentChatTurnMetrics
import com.heymoa.agentchat.infra.AgentChatTurnWatchdogProperties
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.agentchat.infra.redis.AgentChatStreamWriter
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.metrics.MeterCapture
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.dao.DataAccessResourceFailureException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** APP-879. 워치독 생존·활성 턴 게이지·건별 타임아웃 카운터. */
class FailStaleAgentChatTurnsServiceTest :
    DescribeSpec({
        val boot = Instant.parse("2026-10-05T00:00:00Z")

        class Fixture(var now: Instant = boot, enabled: Boolean = false) {
            val clock = object : Clock() {
                override fun getZone(): ZoneId = ZoneId.of("UTC")

                override fun withZone(zone: ZoneId?): Clock = this

                override fun instant(): Instant = now
            }
            val repository = mockk<AgentChatTurnRepository>()
            val reader = mockk<AgentChatStreamReader>()
            val handler = mockk<SettleAgentChatTurnHandler> {
                every { settle(any(), any(), any(), any()) } returns true
                every { settleUnread(any(), any(), any(), any()) } returns true
            }
            val writer = mockk<AgentChatStreamWriter>(relaxed = true)
            val metrics = AgentChatTurnMetrics(clock)
            val service = FailStaleAgentChatTurnsService(
                repository,
                reader,
                writer,
                handler,
                clock,
                metrics,
                AgentChatTurnWatchdogProperties(heartbeatEnabled = enabled),
            )
        }

        fun turn(status: AgentChatTurnStatus, updatedAt: Instant, token: String? = null): AgentChatTurn = mockk {
            every { id } returns "T-$status"
            every { chatId } returns "C"
            every { this@mockk.status } returns status
            every { this@mockk.updatedAt } returns updatedAt
            every { heartbeatToken } returns token
        }

        it("틱이 끝나면 마지막 틱 시각과 활성 턴 수가 갱신된다") {
            val f = Fixture()
            f.now = boot.plusSeconds(60)
            f.repository.apply {
                every { findAllLive() } returns listOf(
                    turn(AgentChatTurnStatus.IN_PROGRESS, f.now),
                    turn(AgentChatTurnStatus.WAITING_APPROVAL, f.now),
                )
            }
            every { f.reader.tail(any()) } returns null

            f.service()

            f.metrics.lastTickEpochSeconds shouldBe f.now.epochSecond
            f.metrics.activeTurns(AgentChatTurnMetrics.IN_PROGRESS) shouldBe 1
            f.metrics.activeTurns(AgentChatTurnMetrics.WAITING_APPROVAL) shouldBe 1
        }

        it("워치독이 멈추면 마지막 틱 시각이 갱신되지 않는다") {
            val f = Fixture()
            val first = f.metrics.lastTickEpochSeconds
            f.now = boot.plusSeconds(600)
            every { f.repository.findAllLive() } throws IllegalStateException("db down")

            shouldThrow<IllegalStateException> { f.service() }

            f.metrics.lastTickEpochSeconds shouldBe first
        }

        it("한 턴이 던져도 틱은 끝나고 시각이 갱신된다") {
            val f = Fixture()
            f.now = boot.plusSeconds(5)
            every { f.repository.findAllLive() } returns listOf(turn(AgentChatTurnStatus.IN_PROGRESS, f.now))
            every { f.reader.tail(any()) } throws IllegalStateException("한 턴만 이상")

            f.service()

            f.metrics.lastTickEpochSeconds shouldBe f.now.epochSecond
        }

        it("5분 조용한 턴을 굳히면 no_progress 로, 꼬리를 못 읽어 굳히면 stream_unread 로 센다") {
            val f = Fixture()
            f.now = boot.plusSeconds(3600)
            val old = f.now.minus(FailStaleAgentChatTurnsService.STALE_WINDOW).minusSeconds(1)
            every { f.repository.findAllLive() } returns listOf(turn(AgentChatTurnStatus.IN_PROGRESS, old))
            MeterCapture().use { meters ->
                every { f.reader.tail(any()) } returns null
                f.service()
                every { f.reader.tail(any()) } throws DataAccessResourceFailureException("valkey down")
                f.service()

                meters.counter("agentchat.watchdog.timed_out", "reason", "no_progress") shouldBe 1.0
                meters.counter("agentchat.watchdog.timed_out", "reason", "stream_unread") shouldBe 1.0
            }
            verify { f.handler.settle("C", any(), Settler.WATCHDOG, any()) }
            verify { f.handler.settleUnread("C", any(), Settler.WATCHDOG, any()) }
        }

        it("남이 먼저 굳혀 정산이 false 면 타임아웃으로 안 센다") {
            val f = Fixture()
            f.now = boot.plusSeconds(3600)
            val old = f.now.minus(FailStaleAgentChatTurnsService.STALE_WINDOW).minusSeconds(1)
            every { f.repository.findAllLive() } returns listOf(turn(AgentChatTurnStatus.IN_PROGRESS, old))
            every { f.reader.tail(any()) } returns null
            every { f.handler.settle(any(), any(), any(), any()) } returns false

            MeterCapture().use { meters ->
                f.service()

                meters.counter("agentchat.watchdog.timed_out") shouldBe 0.0
            }
        }
        it("지원 생존 키가 있으면 60초 넘는 긴 도구를 내용 진행 상한 안에서 유지한다") {
            val f = Fixture(boot.plusSeconds(120), enabled = true)
            every { f.repository.findAllLive() } returns listOf(turn(AgentChatTurnStatus.IN_PROGRESS, boot, "run-1"))
            every { f.reader.tail(any()) } returns null
            every { f.reader.heartbeatToken(any()) } returns "run-1"
            f.service() shouldBe 0
            verify(exactly = 0) { f.handler.settle(any(), any(), any(), any()) }
        }

        it("내용이 진행해도 생존 키가 없거나 다른 실행이면 60초 이후 굳힌다") {
            for (heartbeat in listOf(null, "old-run")) {
                val f = Fixture(boot.plusSeconds(61), enabled = true)
                every { f.repository.findAllLive() } returns
                    listOf(turn(AgentChatTurnStatus.IN_PROGRESS, boot, "run-1"))
                every { f.reader.tail(any()) } returns
                    AgentChatFrames.token("진행").let { StreamFrame("${f.now.toEpochMilli()}-0", it.name, it.data) }
                every { f.reader.heartbeatToken(any()) } returns heartbeat
                f.service() shouldBe 1
                verify { f.handler.settle("C", any(), Settler.WATCHDOG, any()) }
            }
        }

        it("접수 뒤 초기 60초는 키가 없더라도 유예하며 TTL 뒤 새 유예를 붙이지 않는다") {
            val f = Fixture(boot.plusSeconds(59), enabled = true)
            every { f.repository.findAllLive() } returns listOf(turn(AgentChatTurnStatus.IN_PROGRESS, boot, "run-1"))
            every { f.reader.tail(any()) } returns null
            every { f.reader.heartbeatToken(any()) } returns null
            f.service() shouldBe 0
            f.now = boot.plusSeconds(61)
            f.service() shouldBe 1
        }

        it("생존 키가 계속 있어도 내용이 300초 조용하면 기존 progress timeout이다") {
            val f = Fixture(boot.plusSeconds(301), enabled = true)
            every { f.repository.findAllLive() } returns listOf(turn(AgentChatTurnStatus.IN_PROGRESS, boot, "run-1"))
            every { f.reader.tail(any()) } returns null
            every { f.reader.heartbeatToken(any()) } returns "run-1"
            f.service() shouldBe 1
            verify(exactly = 0) { f.reader.heartbeatToken(any()) }
        }

        it("설정 OFF와 지원 없는 턴은 생존 키를 읽지 않고 300초 창을 쓴다") {
            for ((enabled, token) in listOf(false to "run-1", true to null)) {
                val f = Fixture(boot.plusSeconds(61), enabled = enabled)
                every { f.repository.findAllLive() } returns listOf(turn(AgentChatTurnStatus.IN_PROGRESS, boot, token))
                every { f.reader.tail(any()) } returns null
                f.service() shouldBe 0
                verify(exactly = 0) { f.reader.heartbeatToken(any()) }
            }
        }

        it("승인 대기는 생존 키가 없어도 기한 없이 기다린다") {
            val f = Fixture(boot.plusSeconds(1000), enabled = true)
            every { f.repository.findAllLive() } returns
                listOf(turn(AgentChatTurnStatus.WAITING_APPROVAL, boot, "run-1"))
            every { f.reader.tail(any()) } returns null
            f.service() shouldBe 0
            verify(exactly = 0) { f.reader.heartbeatToken(any()) }
        }

        it("내용 종료 꼬리는 생존 조회보다 먼저 정산한다") {
            val f = Fixture(boot.plusSeconds(61), enabled = true)
            every { f.repository.findAllLive() } returns listOf(turn(AgentChatTurnStatus.IN_PROGRESS, boot, "run-1"))
            every { f.reader.tail(any()) } returns
                AgentChatFrames.messageEnd("완료").let { StreamFrame("${f.now.toEpochMilli()}-0", it.name, it.data) }
            f.service() shouldBe 1
            verify(exactly = 0) { f.reader.heartbeatToken(any()) }
        }

        it("생존 조회 장애는 마지막 정상 관측 뒤 60초 유예하고 새 인스턴스도 즉시 죽이지 않는다") {
            for (observedBefore in listOf(false, true)) {
                val f = Fixture(boot.plusSeconds(120), enabled = true)
                every { f.repository.findAllLive() } returns
                    listOf(turn(AgentChatTurnStatus.IN_PROGRESS, boot, "run-1"))
                every { f.reader.tail(any()) } returns null
                if (observedBefore) {
                    every { f.reader.heartbeatToken(any()) } returns "run-1"
                    f.service() shouldBe 0
                }
                every { f.reader.heartbeatToken(any()) } throws DataAccessResourceFailureException("valkey down")
                f.service() shouldBe 0
                f.now = f.now.plusSeconds(61)
                f.service() shouldBe 1
            }
        }
    })
