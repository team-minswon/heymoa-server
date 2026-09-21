package com.heymoa.integration.infra

import com.heymoa.integration.integrationProperties
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.springframework.security.crypto.encrypt.Encryptors

class TokenEncryptorTest :
    DescribeSpec({
        val properties = integrationProperties()
        val encryptor = TokenEncryptor(properties)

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

        describe("옛 `Encryptors.delux` 암호문은") {
            // **읽지 못하는 것이 정상이다.** 키 유도가 다르다(PBKDF2-HMAC-SHA1 1,024회 →
            // SHA256 600,000회). 그래서 이 교체는 **운영 `tool_connections` 를 비우고 배포**해야 하고,
            // 사용자는 Linear·GitHub 을 재연동한다.
            //
            // 이 단언이 지키는 것은 **조용히 실패하지 않는다**는 성질이다 — GCM 인증 태그가
            // 어긋나면 쓰레기 평문이 나오는 대신 예외가 난다. 남은 행이 있어도 오염이 아니라 오류다.
            it("복호되지 않고 터진다 — 조용히 쓰레기를 뱉지 않는다") {
                @Suppress("DEPRECATION")
                val legacy = Encryptors
                    .delux(properties.encryption.key, properties.encryption.salt)
                    .encrypt("linear-refresh-token-abc123")

                shouldThrowAny { encryptor.decrypt(legacy) }
            }
        }
    })
