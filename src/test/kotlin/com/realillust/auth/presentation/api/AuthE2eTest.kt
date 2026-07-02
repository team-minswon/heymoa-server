package com.realillust.auth.presentation.api

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.RefreshTokenGenerator
import com.realillust.auth.application.SessionRepository
import com.realillust.auth.application.TokenProvider
import com.realillust.auth.domain.Session
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.restassured.RestAssured
import org.assertj.core.api.Assertions
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import java.time.Instant

class AuthE2eTest(
    private val userRepository: UserRepository,
    private val sessionRepository: SessionRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `액세스 토큰 쿠키가 없으면 보호 API를 사용할 수 없다`() {
        RestAssured.given()
            .get("/v1/users/me")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("UNAUTHORIZED"))
    }

    @Test
    fun `리프레시 토큰을 회전하고 액세스 토큰과 리프레시 토큰 쿠키를 설정한다`() {
        val user = userRepository.save(
            User(
                name = "Kim",
                email = "kim@example.com",
                emailVerified = true,
                image = null,
            ),
        )
        val rawRefreshToken = refreshTokenGenerator.generate()
        sessionRepository.save(
            Session(
                userId = user.id,
                token = refreshTokenGenerator.hash(rawRefreshToken),
                expiresAt = Instant.now().plus(authProperties.refreshToken.ttl),
                ipAddress = "127.0.0.1",
                userAgent = "test",
            ),
        )

        val response = RestAssured.given()
            .cookie(authProperties.refreshToken.cookie.name, rawRefreshToken)
            .post("/v1/auth/refresh")
            .then()
            .statusCode(HttpStatus.OK.value())
            .extract()

        val setCookieHeaders = response.headers().getValues(HttpHeaders.SET_COOKIE)
        Assertions.assertThat(setCookieHeaders)
            .anyMatch { it.startsWith("${authProperties.accessToken.cookie.name}=") }
            .anyMatch { it.startsWith("${authProperties.refreshToken.cookie.name}=") }
            .anyMatch { it.contains("HttpOnly") }
            .anyMatch { it.contains("SameSite=Lax") }
    }

    @Test
    fun `액세스 토큰 쿠키가 유효하면 현재 사용자를 조회한다`() {
        val user = userRepository.save(
            User(
                name = "Cookie User",
                email = "cookie-user@example.com",
                emailVerified = true,
                image = "https://example.com/me.png",
            ),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/users/me")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.email", equalTo("cookie-user@example.com"))
            .body("data.onboardingCompleted", equalTo(false))
    }

    @Test
    fun `로그아웃은 세션을 폐기하고 액세스 토큰과 리프레시 토큰 쿠키를 만료한다`() {
        val user = userRepository.save(
            User(
                name = "Logout User",
                email = "logout@example.com",
                emailVerified = true,
                image = null,
            ),
        )
        val rawRefreshToken = refreshTokenGenerator.generate()
        sessionRepository.save(
            Session(
                userId = user.id,
                token = refreshTokenGenerator.hash(rawRefreshToken),
                expiresAt = Instant.now().plus(authProperties.refreshToken.ttl),
                ipAddress = "127.0.0.1",
                userAgent = "test",
            ),
        )

        val response = RestAssured.given()
            .cookie(authProperties.refreshToken.cookie.name, rawRefreshToken)
            .post("/v1/auth/logout")
            .then()
            .statusCode(HttpStatus.OK.value())
            .extract()

        val setCookieHeaders = response.headers().getValues(HttpHeaders.SET_COOKIE)
        Assertions.assertThat(setCookieHeaders)
            .anyMatch {
                it.startsWith("${authProperties.accessToken.cookie.name}=") &&
                    (it.contains("Max-Age=0") || it.contains("max-age=0"))
            }
            .anyMatch {
                it.startsWith("${authProperties.refreshToken.cookie.name}=") &&
                    (it.contains("Max-Age=0") || it.contains("max-age=0"))
            }
    }
}
