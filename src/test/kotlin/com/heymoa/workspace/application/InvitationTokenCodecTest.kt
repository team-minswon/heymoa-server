package com.heymoa.workspace.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldHaveLength

class InvitationTokenCodecTest :
    DescribeSpec({
        val codec = InvitationTokenCodec()

        describe("토큰 발급") {
            it("토큰은 base64url 43자, digest는 hex 64자다") {
                val issued = codec.issue()
                issued.token shouldHaveLength 43
                issued.digest shouldHaveLength 64
                issued.digest shouldBe codec.digest(issued.token)
            }
            it("매번 다른 토큰을 발급한다") {
                codec.issue().token shouldNotBe codec.issue().token
            }
        }

        describe("digest 계산") {
            it("같은 토큰은 같은 digest로, 다른 토큰은 다른 digest로 뭉갠다") {
                codec.digest("token-a") shouldBe codec.digest("token-a")
                codec.digest("token-a") shouldNotBe codec.digest("token-b")
            }
        }
    })
