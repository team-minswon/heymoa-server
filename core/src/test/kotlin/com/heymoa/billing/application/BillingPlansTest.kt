package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class BillingPlansTest :
    DescribeSpec({
        val properties = BillingProperties(plan = BillingProperties.Plan(amountKrw = 9_900))

        describe("청구 금액은") {
            it("단가에 수량을 곱한다 — 지금 수량은 1 이다") {
                planSnapshotOf(properties, null).amountKrw shouldBe 9_900
                planSnapshotOf(properties, null, quantity = 3).amountKrw shouldBe 29_700
            }

            it("수량이 1 보다 작으면 만들지 않는다") {
                shouldThrow<IllegalArgumentException> { planSnapshotOf(properties, null, quantity = 0) }
            }
        }
    })
