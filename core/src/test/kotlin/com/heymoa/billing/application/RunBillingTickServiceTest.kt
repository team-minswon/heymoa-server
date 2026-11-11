package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.metrics.MeterCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.confirmVerified
import io.mockk.mockk
import java.time.Clock

class RunBillingTickServiceTest :
    DescribeSpec({
        describe("집행 목록이 비면") {
            it("실행 tick 은 발급·승인·환불 저장소를 부르지 않고 바로 끝난다") {
                val setups = mockk<SetupRepository>()
                val attempts = mockk<PaymentAttemptRepository>()
                val refunds = mockk<RefundRepository>()
                val tick = RunBillingTickService(
                    setups,
                    attempts,
                    mockk(),
                    mockk(),
                    refunds,
                    mockk(),
                    BillingProperties(enforcedWorkspaceIds = emptySet()),
                    Clock.systemUTC(),
                )

                tick() shouldBe 0

                confirmVerified(setups, attempts, refunds)
            }

            it("복구 tick 도 저장소·삭제·만료·감시를 부르지 않고 바로 끝난다(결제 기능이 꺼져 있다)") {
                val setups = mockk<SetupRepository>()
                val attempts = mockk<PaymentAttemptRepository>()
                val refunds = mockk<RefundRepository>()
                val keyDeletion = mockk<BillingKeyDeletionHandler>()
                val expire = mockk<ExpireBillingSetupsHandler>()
                val watch = mockk<WatchBillingHandler>()
                val tick = RecoverBillingTickService(
                    setups,
                    attempts,
                    mockk(),
                    mockk(),
                    refunds,
                    mockk(),
                    keyDeletion,
                    expire,
                    watch,
                    BillingProperties(enforcedWorkspaceIds = emptySet()),
                    Clock.systemUTC(),
                )

                tick() shouldBe 0

                confirmVerified(setups, attempts, refunds, keyDeletion, expire, watch)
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
                    mockk(),
                    mockk(),
                    WatchBillingHandler(repository, BillingProperties(), metrics),
                    BillingProperties(enforcedWorkspaceIds = emptySet()),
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
    })
