package com.realillust.common.presentation.security

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper

class HttpCookieOAuth2AuthorizationRequestRepositoryTest {

    private val repository = HttpCookieOAuth2AuthorizationRequestRepository(jacksonObjectMapper())

    @Test
    fun `return path는 내부 경로만 허용한다`() {
        repository.normalizeReturnTo("/editor/123?tab=a") shouldBe "/editor/123?tab=a"
        repository.normalizeReturnTo(null) shouldBe "/"
        repository.normalizeReturnTo("") shouldBe "/"
        repository.normalizeReturnTo("https://evil.example") shouldBe "/"
        repository.normalizeReturnTo("//evil.example") shouldBe "/"
        repository.normalizeReturnTo("javascript:alert(1)") shouldBe "/"
    }
}
