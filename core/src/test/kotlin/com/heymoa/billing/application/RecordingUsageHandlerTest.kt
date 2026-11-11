package com.heymoa.billing.application

import com.heymoa.shared.application.ProjectReader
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
        val projects = mockk<ProjectReader>()
        val handler = RecordingUsageHandler(
            usage,
            subscriptions,
            grants,
            mockk(),
            mockk(),
            projects,
            BillingProperties(),
            mockk(),
        )

        it("봉인 정산·예약 해제·준비·삭제 판정이 저장소와 프로젝트를 조회하지 않는다") {
            handler.settle("S", "P", 1_000, closed = false)
            handler.settle("S", "P", 1_000, closed = true)
            handler.release("S")
            handler.prepare("W", java.time.Instant.EPOCH) shouldBe null
            handler.tracksUsage() shouldBe false
            handler.hasUsage("S") shouldBe false

            confirmVerified(usage, subscriptions, grants, projects)
        }
    })
