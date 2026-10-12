package com.heymoa.shared.application

import io.kotest.core.spec.style.DescribeSpec
import io.mockk.clearMocks
import io.mockk.mockk
import io.mockk.verify
import org.springframework.transaction.support.TransactionSynchronizationManager

class ProductEventsTest :
    DescribeSpec({
        val port = mockk<ProductEventPort>(relaxed = true)
        val events = ProductEvents(port, TestTraffic(setOf("W-TEST")))
        val event = ProductEvent(ProductEventName.INVITATION_EMAIL_SENT, "U1", "W1")

        beforeEach { clearMocks(port) }

        it("시험 워크스페이스의 사건은 보내지 않는다") {
            events.record(event.copy(workspaceId = "W-TEST"))

            verify(exactly = 0) { port.capture(any()) }
        }

        it("트랜잭션 밖이면 바로 넘긴다") {
            events.record(event)

            verify(exactly = 1) { port.capture(event) }
        }

        // 롤백된 가입·분석을 세지 않는다 — 커밋 콜백이 돌 때만 넘어간다
        it("트랜잭션 안이면 커밋 뒤에만 넘기고 롤백되면 넘기지 않는다") {
            TransactionSynchronizationManager.initSynchronization()
            try {
                events.record(event)
                verify(exactly = 0) { port.capture(any()) }

                TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCommit() }
                verify(exactly = 1) { port.capture(event) }
            } finally {
                TransactionSynchronizationManager.clearSynchronization()
            }

            TransactionSynchronizationManager.initSynchronization()
            try {
                events.record(event)
            } finally {
                TransactionSynchronizationManager.clearSynchronization() // 커밋 없이 끝난다 = 롤백
            }
            verify(exactly = 1) { port.capture(any()) }
        }
    })
