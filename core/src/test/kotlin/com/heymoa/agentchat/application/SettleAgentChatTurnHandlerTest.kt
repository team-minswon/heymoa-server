package com.heymoa.agentchat.application

import com.heymoa.shared.application.TestTraffic
import com.heymoa.support.metrics.MeterCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

class SettleAgentChatTurnHandlerTest :
    DescribeSpec({
        it("턴 결과는 정산 트랜잭션이 커밋된 뒤에만 센다") {
            val pending = mutableListOf<TransactionSynchronization>()
            val transactions = mockk<TransactionTemplate> {
                every { execute(any<TransactionCallback<Boolean>>()) } answers {
                    TransactionSynchronizationManager.initSynchronization()
                    try {
                        firstArg<TransactionCallback<Boolean>>().doInTransaction(mockk(relaxed = true))
                    } finally {
                        pending += TransactionSynchronizationManager.getSynchronizations()
                        TransactionSynchronizationManager.clearSynchronization()
                    }
                }
            }
            val handler = SettleAgentChatTurnHandler(
                mockk { every { readAll("T") } returns emptyList() },
                mockk(relaxed = true),
                mockk(relaxed = true) { every { settle("T", any(), any(), any()) } returns true },
                mockk(relaxed = true) { every { lockForKeyShare("C") } returns true },
                mockk(relaxed = true),
                mockk { every { parse(emptyList()) } returns emptyList() },
                mockk(relaxed = true) { every { of(any(), any(), any(), any(), any(), any()) } returns emptyList() },
                mockk(relaxed = true),
                mockk(relaxed = true),
                AgentChatMetrics(TestTraffic(emptySet())),
                AgentChatTurnMetrics(Clock.systemUTC()),
                mockk(relaxed = true),
                Clock.systemUTC(),
                transactions,
                mockk(relaxed = true),
            )

            MeterCapture().use { meters ->
                handler.settle("C", "T", Settler.STOP, SettleAgentChatTurnHandler.Forced.Cancelled) shouldBe true

                meters.counter("agentchat.relay.finished", "outcome", "cancelled") shouldBe 0.0
                meters.timerCount("agentchat.relay.duration", "outcome", "cancelled") shouldBe 0

                pending.forEach { it.afterCommit() }

                meters.counter("agentchat.relay.finished", "outcome", "cancelled") shouldBe 1.0
                meters.timerCount("agentchat.relay.duration", "outcome", "cancelled") shouldBe 1
            }
        }
    })
