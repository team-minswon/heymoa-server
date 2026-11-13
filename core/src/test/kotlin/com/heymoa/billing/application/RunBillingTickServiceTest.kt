package com.heymoa.billing.application

import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.log.StackLogCapture
import com.heymoa.support.metrics.MeterCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock

class RunBillingTickServiceTest :
    DescribeSpec({
        describe("집행 목록이 비고 결제 root 행도 없으면") {
            it("실행 tick 은 존재 확인 한 번만 하고 승인·환불 claim 을 하지 않는다") {
                val attempts = mockk<PaymentAttemptRepository>()
                val refunds = mockk<RefundRepository>()
                val tick = RunBillingTickService(
                    attempts,
                    mockk(),
                    ChargeSendPause(BillingProperties()),
                    refunds,
                    mockk(),
                    BillingProperties(),
                    gate(),
                    Clock.systemUTC(),
                )

                tick() shouldBe 0

                confirmVerified(attempts, refunds)
            }

            it("복구 tick 도 존재 확인 한 번만 하고 저장소·삭제·만료·감시를 부르지 않는다") {
                val attempts = mockk<PaymentAttemptRepository>()
                val refunds = mockk<RefundRepository>()
                val keyDeletion = mockk<BillingKeyDeletionHandler>()
                val expire = mockk<ExpireBillingSetupsHandler>()
                val watch = mockk<WatchBillingHandler>()
                val tick = RecoverBillingTickService(
                    attempts,
                    mockk(),
                    refunds,
                    mockk(),
                    keyDeletion,
                    expire,
                    watch,
                    BillingProperties(),
                    gate(),
                    Clock.systemUTC(),
                )

                tick() shouldBe 0

                confirmVerified(attempts, refunds, keyDeletion, expire, watch)
            }

            it("결제 게이지를 읽어도 결제 표를 읽지 않고 0 이다") {
                val repository = mockk<BillingWatchRepository>()
                val metrics = BillingMetrics(Clock.systemUTC())
                val tick = RecoverBillingTickService(
                    mockk(),
                    mockk(),
                    mockk(),
                    mockk(),
                    mockk(),
                    mockk(),
                    WatchBillingHandler(repository, BillingProperties(), metrics),
                    BillingProperties(),
                    gate(),
                    Clock.systemUTC(),
                )

                MeterCapture().use { meters ->
                    tick() shouldBe 0
                    meters.gauge(BillingMetrics.UNKNOWN_COUNT, "kind", "attempt") shouldBe 0.0
                    meters.gauge(BillingMetrics.UNKNOWN_OLDEST_AGE) shouldBe 0.0
                    meters.gauge(BillingMetrics.MANUAL_REVIEW_COUNT, "kind", "refund") shouldBe 0.0
                }
                confirmVerified(repository)
            }
        }

        describe("항목 처리가 실패하면") {
            it("예상 못 한 실패는 처음 한 번만 스택을 붙이고 반복과 업무 예외는 이름만 남긴다") {
                val attempt = mockk<PaymentAttempt> { every { id } returns "A1" }
                val attempts = mockk<PaymentAttemptRepository> {
                    every { claimDue(any(), any(), any()) } returns listOf(attempt, attempt)
                }
                val refunds = mockk<RefundRepository> { every { claimDue(any(), any(), any()) } returns emptyList() }
                val charge = mockk<ChargeAttemptHandler>()
                val tick = RunBillingTickService(
                    attempts,
                    charge,
                    ChargeSendPause(BillingProperties()),
                    refunds,
                    mockk(),
                    BillingProperties(),
                    BillingWorkerGate(BillingProperties(enforcedWorkspaceIds = setOf("W")), mockk()),
                    Clock.systemUTC(),
                )

                StackLogCapture(RunBillingTickService::class).use { log ->
                    every { charge.charge(any(), any()) } throws IllegalStateException("깨짐")
                    tick()
                    tick()
                    every { charge.charge(any(), any()) } throws BillingStateChangedException()
                    tick()

                    log.events.map { it.throwableProxy != null } shouldBe
                        listOf(true, false, false, false, false, false)
                    log.events.map { it.formattedMessage }.distinct() shouldBe listOf(
                        "결제 실행 실패: attemptId=A1, exception=IllegalStateException",
                        "결제 실행 실패: attemptId=A1, exception=BillingStateChangedException",
                    )
                }
            }
        }

        describe("결제 worker 문") {
            it("목록이 비어도 root 행이 있으면 열리고, 한 번 열리면 다시 묻지 않는다") {
                val subscriptions = mockk<SubscriptionRepository> { every { existsAny() } returns true }
                val gate = BillingWorkerGate(BillingProperties(), subscriptions)

                gate.isOpen() shouldBe true
                gate.isOpen() shouldBe true

                verify(exactly = 1) { subscriptions.existsAny() }
            }

            it("목록이 비어 있지 않으면 묻지 않고 열린다") {
                val subscriptions = mockk<SubscriptionRepository>()

                BillingWorkerGate(BillingProperties(enforcedWorkspaceIds = setOf("W")), subscriptions).isOpen() shouldBe
                    true

                confirmVerified(subscriptions)
            }

            it("목록도 행도 없으면 tick 마다 다시 묻는다") {
                val subscriptions = mockk<SubscriptionRepository> { every { existsAny() } returns false }
                val gate = BillingWorkerGate(BillingProperties(), subscriptions)

                gate.isOpen() shouldBe false
                gate.isOpen() shouldBe false

                verify(exactly = 2) { subscriptions.existsAny() }
            }
        }
    })

private fun gate() = BillingWorkerGate(
    BillingProperties(enforcedWorkspaceIds = emptySet()),
    mockk<SubscriptionRepository> { every { existsAny() } returns false },
)
