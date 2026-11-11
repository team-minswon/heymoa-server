package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.metrics.MeterCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class WatchBillingHandlerTest :
    DescribeSpec({
        val t0 = Instant.parse("2026-11-11T00:00:00Z")
        val metrics = BillingMetrics(Clock.fixed(t0, ZoneOffset.UTC))

        class Counts(var value: BillingWatchCounts = BillingWatchCounts()) : BillingWatchRepository {
            override fun count(now: Instant, staleBefore: Instant, policyEndedSince: Instant, policyVersion: String) =
                value

            // 감시는 건수만 읽는다 — 운영자 목록(APP-1576)은 이 시험에서 쓰이지 않는다
            override fun findReviews(): List<BillingReview> = emptyList()

            override fun findReview(kind: BillingReviewKind, id: String): BillingReview? = null
        }

        describe("결제 이상 감시는") {
            it("모두 0 이면 남기지 않는다") {
                WatchBillingHandler(Counts(), BillingProperties(), metrics).watch(t0) shouldBe false
            }

            it("같은 건수는 한 시간에 한 번, 건수가 바뀌면 바로, 0 이 됐다 다시 생기면 바로 남긴다") {
                val counts = Counts(BillingWatchCounts(reviewAttempts = 1))
                val handler = WatchBillingHandler(counts, BillingProperties(), metrics)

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

            it("결과 불명은 ERROR 를 남기지 않고 게이지만 바꾸며, 확정되면 게이지가 0 이 된다") {
                val counts = Counts(
                    BillingWatchCounts(
                        unknownAttempts = 2,
                        unknownRefunds = 1,
                        oldestUnknownSince = t0 - Duration.ofMinutes(20),
                        reviewAttempts = 1,
                    ),
                )
                val handler = WatchBillingHandler(counts, BillingProperties(), metrics)
                MeterCapture().use { meters ->
                    handler.watch(t0) shouldBe true
                    meters.gauge(BillingMetrics.UNKNOWN_COUNT, "kind", "attempt") shouldBe 2.0
                    meters.gauge(BillingMetrics.UNKNOWN_COUNT, "kind", "refund") shouldBe 1.0
                    meters.gauge(BillingMetrics.UNKNOWN_OLDEST_AGE) shouldBe 1200.0
                    meters.gauge(BillingMetrics.MANUAL_REVIEW_COUNT, "kind", "attempt") shouldBe 1.0

                    // 경과 시각만 바뀌어도 같은 이상 건수라 다시 남기지 않는다
                    counts.value =
                        counts.value.copy(oldestUnknownSince = t0 - Duration.ofMinutes(25), unknownAttempts = 3)
                    handler.watch(t0 + Duration.ofMinutes(1)) shouldBe false
                    meters.gauge(BillingMetrics.UNKNOWN_COUNT, "kind", "attempt") shouldBe 3.0

                    counts.value = BillingWatchCounts()
                    handler.watch(t0 + Duration.ofMinutes(2)) shouldBe false
                    meters.gauge(BillingMetrics.UNKNOWN_COUNT, "kind", "attempt") shouldBe 0.0
                    meters.gauge(BillingMetrics.UNKNOWN_OLDEST_AGE) shouldBe 0.0
                    meters.gauge(BillingMetrics.MANUAL_REVIEW_COUNT, "kind", "attempt") shouldBe 0.0
                }
            }
        }
    })
