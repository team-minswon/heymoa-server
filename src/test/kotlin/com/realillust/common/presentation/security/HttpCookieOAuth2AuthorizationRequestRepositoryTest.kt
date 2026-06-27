package com.realillust.common.presentation.security

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import tools.jackson.module.kotlin.jacksonObjectMapper

class HttpCookieOAuth2AuthorizationRequestRepositoryTest :
    DescribeSpec({

        val repository = HttpCookieOAuth2AuthorizationRequestRepository(jacksonObjectMapper())

        describe("return path 정규화") {
            it("내부 경로는 유지한다") {
                repository.normalizeReturnTo("/editor/123?tab=a") shouldBe "/editor/123?tab=a"
            }

            it("비어 있거나 외부로 이동할 수 있는 값은 기본 경로로 바꾼다") {
                repository.normalizeReturnTo(null) shouldBe "/"
                repository.normalizeReturnTo("") shouldBe "/"
                repository.normalizeReturnTo("https://evil.example") shouldBe "/"
                repository.normalizeReturnTo("//evil.example") shouldBe "/"
            }
        }
    })
