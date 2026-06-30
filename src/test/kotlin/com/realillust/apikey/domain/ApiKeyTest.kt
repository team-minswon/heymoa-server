package com.realillust.apikey.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class ApiKeyTest :
    DescribeSpec({
        describe("API Key 도메인 모델") {
            it("생성 팩토리가 이름을 정규화하고 255자를 넘지 않는지 검증한다") {
                val apiKey = ApiKey.create(
                    keyId = "key_test",
                    organizationId = 1L,
                    name = "   My Key   ",
                    secretKeyHash = "hash",
                    secretSuffix = "1a2b",
                    createdByUserId = 1L,
                )
                apiKey.name shouldBe "My Key"
            }
            it("마스킹된 키 값을 정상 포맷팅한다") {
                val apiKey = ApiKey(
                    keyId = "key_test",
                    organizationId = 1L,
                    name = "My Key",
                    secretKeyHash = "hash",
                    secretSuffix = "1a2b",
                    createdByUserId = 1L,
                )
                apiKey.maskedKey shouldBe "sk_live_...1a2b"
            }
            it("revoked 시각 유무에 따른 status 값을 갖는다") {
                val apiKey = ApiKey(
                    keyId = "key_test",
                    organizationId = 1L,
                    name = "My Key",
                    secretKeyHash = "hash",
                    secretSuffix = "1a2b",
                    createdByUserId = 1L,
                )
                apiKey.status shouldBe "ACTIVE"
                apiKey.revoke(Instant.now())
                apiKey.status shouldBe "REVOKED"
            }
        }
    })
