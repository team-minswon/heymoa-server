package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.confirmVerified
import io.mockk.mockk

/** 집행 목록이 비면(운영 기본) 사용량 포트는 저장소·조회에 닿지 않는다 — 봉인·종료·삭제 트랜잭션에 SQL·실패 지점을 더하지 않는다. */
class RecordingUsageHandlerTest :
    DescribeSpec({
        val usage = mockk<RecordingUsageRepository>()
        val subscriptions = mockk<SubscriptionRepository>()
        val grants = mockk<EntitlementGrantRepository>()
        val handler = RecordingUsageHandler(
            usage,
            subscriptions,
            grants,
            mockk(),
            mockk(),
            mockk(),
            BillingProviderRegistry(emptyList(), BillingProperties()),
            BillingProperties(),
            mockk(),
        )

        it("봉인 정산·준비·삭제 판정이 저장소를 조회하지 않는다") {
            handler.settle("S", 1_000)
            handler.prepare("W", java.time.Instant.EPOCH) shouldBe null
            handler.tracksUsage() shouldBe false
            handler.usagePeriodIdOf("S") shouldBe null

            confirmVerified(usage, subscriptions, grants)
        }
    })
