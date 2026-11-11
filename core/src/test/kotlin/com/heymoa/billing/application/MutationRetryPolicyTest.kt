package com.heymoa.billing.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class MutationRetryPolicyTest :
    DescribeSpec({
        val sentAt = Instant.parse("2026-11-01T00:00:00Z")

        describe("재전송 기간이 있으면") {
            val policy = MutationRetryPolicy(Duration.ofDays(14))

            it("아직 안 보낸 요청은 보낸다") { policy.mayResend(null, sentAt.plus(Duration.ofDays(100))) shouldBe true }
            it("기한 안이면 다시 보낸다") { policy.mayResend(sentAt, sentAt.plus(Duration.ofDays(13))) shouldBe true }
            it("기한 시각부터는 보내지 않고 조회만 한다") {
                policy.mayResend(sentAt, sentAt.plus(Duration.ofDays(14))) shouldBe false
                policy.mayResend(sentAt, sentAt.plus(Duration.ofDays(20))) shouldBe false
            }
            it("기한은 첫 전송 시각부터 센다") { policy.deadlineFor(sentAt) shouldBe sentAt.plus(Duration.ofDays(14)) }
        }
    })
