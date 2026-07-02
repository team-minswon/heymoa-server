package com.realillust.common.presentation.security

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.realillust.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames

class HttpCookieOAuth2AuthorizationRequestRepositoryTest :
    DescribeSpec({

        val repository = HttpCookieOAuth2AuthorizationRequestRepository(jacksonObjectMapper())

        describe("반환 경로 정규화") {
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

        describe("OAuth2 임시 쿠키") {
            it("저장한 인증 요청을 콜백 요청에서 복원한다") {
                val authorizationRequest = oauth2AuthorizationRequest()
                val saveRequest = MockHttpServletRequest().apply {
                    setParameter("returnTo", "/terms")
                }
                val saveResponse = MockHttpServletResponse()

                repository.saveAuthorizationRequest(authorizationRequest, saveRequest, saveResponse)

                val callbackRequest = MockHttpServletRequest().apply {
                    setCookies(oauth2AuthRequestCookie(saveResponse))
                }
                val loaded = repository.loadAuthorizationRequest(callbackRequest)

                loaded?.authorizationUri shouldBe authorizationRequest.authorizationUri
                loaded?.clientId shouldBe authorizationRequest.clientId
                loaded?.redirectUri shouldBe authorizationRequest.redirectUri
                loaded?.state shouldBe authorizationRequest.state
                loaded?.attributes?.get(PkceParameterNames.CODE_VERIFIER) shouldBe "verifier"
                loaded?.additionalParameters?.get(PkceParameterNames.CODE_CHALLENGE) shouldBe "challenge"
            }
        }
    })

private fun oauth2AuthRequestCookie(response: MockHttpServletResponse): jakarta.servlet.http.Cookie =
    response.getCookie(HttpCookieOAuth2AuthorizationRequestRepository.OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME)!!

private fun oauth2AuthorizationRequest(): OAuth2AuthorizationRequest = OAuth2AuthorizationRequest.authorizationCode()
    .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
    .clientId("client-id")
    .redirectUri("http://localhost:8080/v1/auth/oauth2/callback/google")
    .scopes(setOf("openid", "profile", "email"))
    .state("state")
    .attributes(
        mapOf(
            OAuth2ParameterNames.REGISTRATION_ID to "google",
            PkceParameterNames.CODE_VERIFIER to "verifier",
        ),
    )
    .additionalParameters(
        mapOf(
            PkceParameterNames.CODE_CHALLENGE to "challenge",
            PkceParameterNames.CODE_CHALLENGE_METHOD to "S256",
        ),
    )
    .build()
