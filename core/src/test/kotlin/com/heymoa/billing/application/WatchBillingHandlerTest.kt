package com.heymoa.billing.application

import ch.qos.logback.classic.Level
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import io.kotest.assertions.throwables.shouldThrow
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
            var failing = false
            var overdue = emptyList<OverdueCharge>()
            val flagCalls = mutableListOf<Instant>()

            override fun count(now: Instant, staleBefore: Instant, policyEndedSince: Instant, policyVersion: String) =
                if (failing) throw IllegalStateException("db down") else value

            override fun flagOverdueCharges(dispatchedBefore: Instant, now: Instant): List<OverdueCharge> {
                flagCalls += dispatchedBefore
                return overdue.also { overdue = emptyList() }
            }

            override fun findReviews(): List<BillingReview> = emptyList()

            override fun findReview(kind: BillingReviewKind, id: String): BillingReview? = null
        }

        class Memory : BillingAlarmMemoryPort {
            var last: BillingWatchCounts? = null

            override fun rememberIfDue(counts: BillingWatchCounts, repeatEvery: Duration) =
                (counts != last).also { last = counts }

            override fun forget() {
                last = null
            }
        }

        describe("결제 이상 감시는") {
            it("모두 0 이면 남기지 않는다") {
                WatchBillingHandler(Counts(), BillingProperties(), metrics, Memory()).watch(t0) shouldBe false
            }

            it("같은 건수는 기억이 남아 있는 동안 한 번, 건수가 바뀌면 바로, 0 이 됐다 다시 생기면 바로 남긴다") {
                val counts = Counts(BillingWatchCounts(reviewAttempts = 1))
                val handler = WatchBillingHandler(counts, BillingProperties(), metrics, Memory())

                handler.watch(t0) shouldBe true
                handler.watch(t0 + Duration.ofMinutes(1)) shouldBe false

                counts.value = BillingWatchCounts(reviewAttempts = 1, stalledAttempts = 2)
                handler.watch(t0 + Duration.ofMinutes(2)) shouldBe true

                counts.value = BillingWatchCounts()
                handler.watch(t0 + Duration.ofMinutes(3)) shouldBe false
                counts.value = BillingWatchCounts(reviewAttempts = 1, stalledAttempts = 2)
                handler.watch(t0 + Duration.ofMinutes(4)) shouldBe true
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
                val handler = WatchBillingHandler(counts, BillingProperties(), metrics, Memory())
                MeterCapture().use { meters ->
                    handler.watch(t0) shouldBe true
                    meters.gauge(BillingMetrics.UNKNOWN_COUNT, "kind", "attempt") shouldBe 2.0
                    meters.gauge(BillingMetrics.UNKNOWN_COUNT, "kind", "refund") shouldBe 1.0
                    meters.gauge(BillingMetrics.UNKNOWN_OLDEST_AGE) shouldBe 1200.0
                    meters.gauge(BillingMetrics.MANUAL_REVIEW_COUNT, "kind", "attempt") shouldBe 1.0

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

            it("끝까지 성공하면 마지막 성공 시각을 옮기고 0 건이어도 옮기며 DB 가 실패하면 그대로 둔다") {
                val counts = Counts()
                val handler = WatchBillingHandler(counts, BillingProperties(), metrics, Memory())
                MeterCapture().use { meters ->
                    handler.watch(t0) shouldBe false
                    meters.gauge(BillingMetrics.WATCH_LAST_SUCCESS) shouldBe t0.epochSecond.toDouble()

                    counts.failing = true
                    shouldThrow<IllegalStateException> { handler.watch(t0 + Duration.ofMinutes(1)) }
                    meters.gauge(BillingMetrics.WATCH_LAST_SUCCESS) shouldBe t0.epochSecond.toDouble()
                }
            }

            it("첫 전송 뒤 시한을 넘긴 미확정 승인마다 수동 확인 WARN 한 줄을 남기고 시한은 지금에서 unknown-alert-after 를 뺀 시각이다") {
                val counts = Counts().apply {
                    overdue = listOf(
                        OverdueCharge("0ATTEMPT00001", "0WORKSPACE001", "hm-1", "PG_NOT_FOUND"),
                        OverdueCharge("0ATTEMPT00002", "0WORKSPACE001", "hm-2", "PG_RESULT_UNKNOWN"),
                    )
                }
                LogCapture(WatchBillingHandler::class).use { log ->
                    WatchBillingHandler(counts, BillingProperties(), metrics, Memory()).watch(t0)

                    log.lines("결제 승인 결과 불명", Level.WARN) shouldBe listOf(
                        "결제 승인 결과 불명: workspaceId=0WORKSPACE001, attemptId=0ATTEMPT00001, orderId=hm-1, " +
                            "manualReview=true, reason=PG_NOT_FOUND",
                        "결제 승인 결과 불명: workspaceId=0WORKSPACE001, attemptId=0ATTEMPT00002, orderId=hm-2, " +
                            "manualReview=true, reason=PG_RESULT_UNKNOWN",
                    )
                }
                counts.flagCalls shouldBe listOf(t0 - Duration.ofMinutes(10))
            }
        }
    })
