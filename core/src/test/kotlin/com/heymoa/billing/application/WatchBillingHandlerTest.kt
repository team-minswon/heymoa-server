package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class WatchBillingHandlerTest :
    DescribeSpec({
        val t0 = Instant.parse("2026-11-11T00:00:00Z")

        class Counts(var value: BillingWatchCounts = BillingWatchCounts()) : BillingWatchRepository {
            override fun count(now: Instant, staleBefore: Instant, policyEndedSince: Instant, policyVersion: String) =
                value
        }

        describe("결제 이상 감시는") {
            it("모두 0 이면 남기지 않는다") {
                WatchBillingHandler(Counts(), BillingProperties()).watch(t0) shouldBe false
            }

            it("같은 건수는 한 시간에 한 번, 건수가 바뀌면 바로, 0 이 됐다 다시 생기면 바로 남긴다") {
                val counts = Counts(BillingWatchCounts(reviewAttempts = 1))
                val handler = WatchBillingHandler(counts, BillingProperties())

                handler.watch(t0) shouldBe true
                handler.watch(t0 + Duration.ofMinutes(59)) shouldBe false
                handler.watch(t0 + Duration.ofHours(1)) shouldBe true

                counts.value = BillingWatchCounts(reviewAttempts = 1, stalledAttempts = 2)
                handler.watch(t0 + Duration.ofMinutes(61)) shouldBe true

                counts.value = BillingWatchCounts()
                handler.watch(t0 + Duration.ofMinutes(62)) shouldBe false
                counts.value = BillingWatchCounts(reviewAttempts = 1, stalledAttempts = 2)
                handler.watch(t0 + Duration.ofMinutes(63)) shouldBe true
            }
        }
    })
