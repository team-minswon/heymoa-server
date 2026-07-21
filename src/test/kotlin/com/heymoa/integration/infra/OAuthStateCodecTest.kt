package com.heymoa.integration.infra

import com.heymoa.integration.application.exception.InvalidOAuthStateException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.integrationProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class OAuthStateCodecTest :
    DescribeSpec({
        val codec = OAuthStateCodec(integrationProperties(stateKey = "state-secret"))

        describe("encode/decode는") {
            it("서명한 state를 왕복 복원한다") {
                val state = codec.encode("0HZX2K7M9Q4AB", ToolProvider.LINEAR, "nonce-123")

                val decoded = codec.decode(state)

                decoded.userId shouldBe "0HZX2K7M9Q4AB"
                decoded.provider shouldBe ToolProvider.LINEAR
                decoded.nonce shouldBe "nonce-123"
            }

            it("변조된 서명을 거부한다") {
                val state = codec.encode("0HZX2K7M9Q4AB", ToolProvider.GITHUB, "nonce")

                shouldThrow<InvalidOAuthStateException> { codec.decode(state + "tampered") }
            }

            it("다른 키로 서명한 state를 거부한다") {
                val other = OAuthStateCodec(integrationProperties(stateKey = "other-key"))
                val state = other.encode("0HZX2K7M9Q4AB", ToolProvider.GITHUB, "nonce")

                shouldThrow<InvalidOAuthStateException> { codec.decode(state) }
            }

            it("형식이 잘못된 state를 거부한다") {
                shouldThrow<InvalidOAuthStateException> { codec.decode("not-a-valid-state") }
            }
        }
    })
