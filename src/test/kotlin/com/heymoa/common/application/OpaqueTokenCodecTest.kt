package com.heymoa.common.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.ints.shouldBeExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldHaveLength
import java.util.Base64

class OpaqueTokenCodecTest :
    DescribeSpec({
        describe("불투명 토큰") {
            val hashSecret = "test-secret-at-least-32-bytes-long"

            it("256비트 원문과 HMAC SHA-256 digest를 만든다") {
                val codec = OpaqueTokenCodec()

                val issued = codec.issue(hashSecret)

                Base64.getUrlDecoder().decode(issued.rawValue).size shouldBeExactly 32
                issued.digest shouldBe codec.digest(issued.rawValue, hashSecret)
                issued.digest shouldHaveLength 64
            }

            it("발급할 때마다 다른 원문을 만든다") {
                val codec = OpaqueTokenCodec()

                codec.issue(hashSecret).rawValue shouldNotBe codec.issue(hashSecret).rawValue
            }
        }
    })
