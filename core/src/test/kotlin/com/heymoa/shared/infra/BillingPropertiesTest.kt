package com.heymoa.shared.infra

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class BillingPropertiesTest :
    DescribeSpec({
        describe("집행 목록은") {
            it("비면 어느 공간도, id 목록이면 그 공간만, * 면 모든 공간을 대상으로 본다") {
                BillingProperties().enforces("0WORKSPACE001") shouldBe false
                BillingProperties(enforcedWorkspaceIds = setOf("0WORKSPACE001")).run {
                    enforces("0WORKSPACE001") shouldBe true
                    enforces("0WORKSPACE002") shouldBe false
                }
                BillingProperties(enforcedWorkspaceIds = setOf(BillingProperties.ALL_WORKSPACES))
                    .enforces("0WORKSPACE002") shouldBe true
            }

            it("* 와 공간 id 를 섞으면 거절한다") {
                shouldThrow<IllegalArgumentException> {
                    BillingProperties(enforcedWorkspaceIds = setOf(BillingProperties.ALL_WORKSPACES, "0WORKSPACE001"))
                }
            }
        }
    })
