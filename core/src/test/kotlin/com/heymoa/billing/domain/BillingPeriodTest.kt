package com.heymoa.billing.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime

class BillingPeriodTest :
    DescribeSpec({
        fun kst(text: String): Instant = LocalDateTime.parse(text).atZone(BillingAnchor.SEOUL).toInstant()

        describe("기준일이 31일이면") {
            val first = BillingAnchor.firstPeriod(kst("2026-01-31T10:00:00"))
            val anchor = BillingAnchor.of(kst("2026-01-31T10:00:00"))

            it("짧은 달은 말일로 당기고 다음 달에는 원 기준일로 돌아온다") {
                val second = anchor.periodAfter(first)
                val third = anchor.periodAfter(second)

                first shouldBe BillingPeriod(kst("2026-01-31T10:00:00"), kst("2026-02-28T10:00:00"))
                second shouldBe BillingPeriod(kst("2026-02-28T10:00:00"), kst("2026-03-31T10:00:00"))
                third shouldBe BillingPeriod(kst("2026-03-31T10:00:00"), kst("2026-04-30T10:00:00"))
            }

            it("윤년 2월은 29일로 당긴다") {
                val leapFirst = BillingAnchor.firstPeriod(kst("2028-01-31T10:00:00"))

                leapFirst.end shouldBe kst("2028-02-29T10:00:00")
                BillingAnchor.of(kst("2028-01-31T10:00:00")).periodAfter(leapFirst).end shouldBe
                    kst("2028-03-31T10:00:00")
            }
        }

        describe("기준점은") {
            it("UTC 가 아니라 서울 날짜로 정한다 — UTC 1월 31일 15시는 서울 2월 1일 0시다") {
                val approvedAt = Instant.parse("2026-01-31T15:00:00Z")

                BillingAnchor.of(approvedAt) shouldBe BillingAnchor(1, LocalTime.MIDNIGHT)
                BillingAnchor.firstPeriod(approvedAt) shouldBe
                    BillingPeriod(kst("2026-02-01T00:00:00"), kst("2026-03-01T00:00:00"))
            }

            it("초 아래를 잘라 첫 기간이 승인 시각을 포함한다") {
                val approvedAt = kst("2026-03-31T23:59:59.999")
                val period = BillingAnchor.firstPeriod(approvedAt)

                (approvedAt in period) shouldBe true
                period.end shouldBe kst("2026-04-30T23:59:59")
            }
        }

        describe("기간은 [start, end) 라") {
            val period = BillingPeriod(kst("2026-01-31T10:00:00"), kst("2026-02-28T10:00:00"))

            it("시작 시각은 들고 끝 시각은 들지 않는다") {
                (period.start in period) shouldBe true
                (period.end in period) shouldBe false
                (period.end.minusNanos(1) in period) shouldBe true
            }
        }
    })
