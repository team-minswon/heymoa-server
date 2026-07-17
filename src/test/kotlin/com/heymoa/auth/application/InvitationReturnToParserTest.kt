package com.heymoa.auth.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class InvitationReturnToParserTest :
    DescribeSpec({
        val parser = InvitationReturnToParser()

        describe("초대 returnTo 해석") {
            it("정확한 초대 경로에서 TSID를 추출한다") {
                parser.parseInvitationId("/invitations/0HZX2K7M9Q4AB") shouldBe "0HZX2K7M9Q4AB"
            }

            it("다른 경로나 잘못된 TSID는 초대 문맥으로 취급하지 않는다") {
                parser.parseInvitationId("/workspaces").shouldBeNull()
                parser.parseInvitationId("/invitations/not-a-tsid").shouldBeNull()
                parser.parseInvitationId("/invitations/0HZX2K7M9Q4AB/accept").shouldBeNull()
            }
        }
    })
