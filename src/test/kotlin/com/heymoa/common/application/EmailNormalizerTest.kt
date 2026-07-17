package com.heymoa.common.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class EmailNormalizerTest :
    DescribeSpec({
        describe("이메일 정규화") {
            it("앞뒤 공백을 제거하고 ROOT 로케일 기준 소문자로 바꾼다") {
                EmailNormalizer.normalize("  USER@EXAMPLE.COM  ") shouldBe "user@example.com"
            }
        }
    })
