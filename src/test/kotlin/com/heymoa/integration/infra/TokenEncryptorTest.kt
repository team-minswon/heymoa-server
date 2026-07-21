package com.heymoa.integration.infra

import com.heymoa.integration.integrationProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class TokenEncryptorTest :
    DescribeSpec({
        val encryptor = TokenEncryptor(integrationProperties())

        describe("encrypt/decrypt는") {
            it("왕복하면 원문을 복원한다") {
                val plain = "linear-refresh-token-abc123"

                encryptor.decrypt(encryptor.encrypt(plain)) shouldBe plain
            }

            it("암호문은 평문과 다르다") {
                encryptor.encrypt("secret-token") shouldNotBe "secret-token"
            }

            it("같은 평문도 매번 다른 암호문을 만든다 (랜덤 IV)") {
                encryptor.encrypt("secret-token") shouldNotBe encryptor.encrypt("secret-token")
            }
        }
    })
