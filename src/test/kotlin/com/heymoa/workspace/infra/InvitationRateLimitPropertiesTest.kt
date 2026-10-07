package com.heymoa.workspace.infra

import com.heymoa.shared.infra.InvitationRateLimitProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class InvitationRateLimitPropertiesTest :
    DescribeSpec({
        val limit = InvitationRateLimitProperties(perInviter = 30, perInviterInvitee = 3, perInvitee = 10)

        describe("초대 상한을 넘었는지 볼 때") {
            it("세 수가 모두 상한 미만이면 넘지 않는다") {
                limit.isExceeded(byInviter = 29L, byInviterForInvitee = 2L, forInvitee = 9L) shouldBe false
            }

            it("초대자 기준이 상한에 닿으면 넘는다") {
                limit.isExceeded(byInviter = 30L, byInviterForInvitee = 0L, forInvitee = 0L) shouldBe true
            }

            it("초대자-주소 기준이 상한에 닿으면 넘는다") {
                limit.isExceeded(byInviter = 0L, byInviterForInvitee = 3L, forInvitee = 0L) shouldBe true
            }

            it("주소 기준이 상한에 닿으면 넘는다") {
                limit.isExceeded(byInviter = 0L, byInviterForInvitee = 0L, forInvitee = 10L) shouldBe true
            }

            it("이미 상한을 넘은 값도 넘는다") {
                limit.isExceeded(byInviter = 31L, byInviterForInvitee = 0L, forInvitee = 0L) shouldBe true
                limit.isExceeded(byInviter = 0L, byInviterForInvitee = 4L, forInvitee = 0L) shouldBe true
                limit.isExceeded(byInviter = 0L, byInviterForInvitee = 0L, forInvitee = 11L) shouldBe true
            }
        }
    })
