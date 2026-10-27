package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Duration
import java.time.Instant

class ResolveAgentDelegationHandlerTest :
    DescribeSpec({
        val now = Instant.parse("2026-10-12T00:00:00Z")
        val delegations = mockk<AgentDelegationRepository>()
        val events = mockk<ProductEvents>(relaxed = true)
        val handler = ResolveAgentDelegationHandler(mockk(), delegations, mockk(), mockk(), null, events)
        fun delegation(lastUsedAt: Instant?) = AgentDelegation.restore(
            "D1",
            "U1",
            "W1",
            "Claude",
            now.plus(Duration.ofDays(30)),
            lastUsedAt,
            null,
            null,
            now.minus(Duration.ofDays(1)),
            now.minus(Duration.ofDays(1)),
            AgentCredentialKind.PERSONAL_TOKEN,
            false,
        )

        beforeEach {
            clearMocks(events)
            every { delegations.save(any()) } answers { firstArg() }
        }

        // 매 요청을 보내면 위임당 분당 150회라 무료 상한을 넘긴다 — 처음 한 번만 센다(APP-1071)
        it("한 번도 안 쓴 위임의 첫 요청만 사건으로 남긴다") {
            every { delegations.findByIdForUpdate("D1") } returns delegation(lastUsedAt = null)

            handler.markUsed("D1", now) shouldBe true

            verify(exactly = 1) {
                events.record(ProductEvent(ProductEventName.AGENT_FIRST_USED, "U1", "W1"))
            }
        }

        it("이미 쓴 위임은 사건을 남기지 않는다") {
            every { delegations.findByIdForUpdate("D1") } returns
                delegation(lastUsedAt = now.minus(Duration.ofHours(1)))

            handler.markUsed("D1", now) shouldBe true

            verify(exactly = 0) { events.record(any()) }
        }
    })
