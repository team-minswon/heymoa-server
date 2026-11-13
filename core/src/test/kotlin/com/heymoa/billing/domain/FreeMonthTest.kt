package com.heymoa.billing.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.YearMonth

class FreeMonthTest :
    DescribeSpec({
        describe("Free 달은 대한민국 시간으로 가른다") {
            it("KST 10월 31일 23시 59분 59초는 10월이다") {
                val (month, period) = FreeMonth.of(Instant.parse("2026-10-31T14:59:59Z"))

                month shouldBe YearMonth.of(2026, 10)
                period shouldBe BillingPeriod(
                    Instant.parse("2026-09-30T15:00:00Z"),
                    Instant.parse("2026-10-31T15:00:00Z"),
                )
            }

            it("KST 11월 1일 0시 정각은 11월이다") {
                val (month, period) = FreeMonth.of(Instant.parse("2026-10-31T15:00:00Z"))

                month shouldBe YearMonth.of(2026, 11)
                period shouldBe BillingPeriod(
                    Instant.parse("2026-10-31T15:00:00Z"),
                    Instant.parse("2026-11-30T15:00:00Z"),
                )
            }
        }
    })
