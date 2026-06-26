package com.realillust.auth.application

import com.realillust.support.fixture.testAuthProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldHaveLength
import io.kotest.matchers.string.shouldMatch

class RefreshTokenGeneratorTest :
    DescribeSpec({
        describe("리프레시 토큰 생성") {
            it("URL 안전 base64 문자열로 생성한다") {
                val generator = RefreshTokenGenerator(testAuthProperties())

                val token = generator.generate()

                token shouldHaveLength 43
                token shouldMatch "[A-Za-z0-9_-]+"
            }
        }

        describe("리프레시 토큰 해시") {
            it("같은 원문과 secret에 대해 안정적인 HMAC hex를 반환한다") {
                val generator = RefreshTokenGenerator(testAuthProperties(refreshTokenHashSecret = "hash-secret"))

                val first = generator.hash("raw-refresh-token")
                val second = generator.hash("raw-refresh-token")

                first shouldBe second
                first shouldHaveLength 64
                first shouldMatch "[0-9a-f]+"
            }

            it("해시 비밀값이 다르면 같은 원문도 다른 digest가 된다") {
                val first = RefreshTokenGenerator(testAuthProperties(refreshTokenHashSecret = "first-secret"))
                val second = RefreshTokenGenerator(testAuthProperties(refreshTokenHashSecret = "second-secret"))

                first.hash("raw-refresh-token") shouldNotBe second.hash("raw-refresh-token")
            }
        }
    })
