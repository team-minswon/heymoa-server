package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.shared.infra.AuthProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import jakarta.servlet.http.Cookie
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import java.time.Instant

class ReauthAuthorizationRequestResolverTest :
    DescribeSpec({
        val google = ClientRegistration.withRegistrationId("google")
            .clientId("c")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("https://api.heymoa.app/v1/auth/oauth2/callback/{registrationId}")
            .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
            .tokenUri("https://oauth2.googleapis.com/token")
            .scope("openid")
            .build()
        val decoder = mockk<JwtDecoder>()
        val properties = mockk<AuthProperties> {
            every { accessToken } returns AuthProperties.AccessTokenProperties(
                "s",
                java.time.Duration.ofMinutes(30),
                AuthProperties.CookieProperties("access_token", "/", null, "Lax", true, true),
            )
        }
        val resolver =
            ReauthAuthorizationRequestResolver(InMemoryClientRegistrationRepository(google), decoder, properties)

        fun request(reauth: String?, cookie: String? = null) =
            MockHttpServletRequest("GET", "/v1/auth/oauth2/authorize/google").apply {
                servletPath = "/v1/auth/oauth2/authorize/google"
                reauth?.let { addParameter("reauth", it) }
                cookie?.let { setCookies(Cookie("access_token", it)) }
            }

        describe("인가 요청을 해석하면") {
            it("reauth 가 없으면 평소 로그인 그대로다") {
                val resolved = resolver.resolve(request(null))!!
                resolved.attributes.containsKey(ReauthAuthorizationRequestResolver.PURPOSE_ATTRIBUTE) shouldBe false
                resolved.additionalParameters.containsKey("claims") shouldBe false
            }

            it("재로그인이면 계정 선택과 auth_time 을 청하고 쿠키의 사람·작업을 싣는다") {
                every { decoder.decode("token") } returns Jwt.withTokenValue("token").header("alg", "HS256")
                    .subject("user-id").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build()

                val resolved = resolver.resolve(request("ACCOUNT_DELETION", "token"))!!

                resolved.attributes[ReauthAuthorizationRequestResolver.PURPOSE_ATTRIBUTE] shouldBe "ACCOUNT_DELETION"
                resolved.attributes[ReauthAuthorizationRequestResolver.USER_ATTRIBUTE] shouldBe "user-id"
                resolved.additionalParameters["prompt"] shouldBe "select_account"
                resolved.additionalParameters["claims"].toString() shouldContain "auth_time"
            }

            it("로그인 쿠키가 깨졌으면 시작한 사람 없이 보낸다 — 콜백이 거절한다") {
                every { decoder.decode("broken") } throws BadJwtException("bad")

                val resolved = resolver.resolve(request("WORKSPACE_DELETION", "broken"))!!

                resolved.attributes.containsKey(ReauthAuthorizationRequestResolver.USER_ATTRIBUTE) shouldBe false
            }
        }
    })
