package com.realillust.auth

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.RefreshTokenGenerator
import com.realillust.auth.application.SessionRepository
import com.realillust.auth.application.TokenProvider
import com.realillust.auth.domain.Session
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.kotest.matchers.shouldBe
import io.restassured.RestAssured.given
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import java.time.Instant

class AuthCookieE2eTest(
    private val userRepository: UserRepository,
    private val sessionRepository: SessionRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `refresh token을 회전하고 access token과 refresh token 쿠키를 설정한다`() {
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

        val response = given()
            .cookie(authProperties.refreshToken.cookie.name, rawRefreshToken)
            .post("/api/v1/auth/refresh")
            .then()
            .statusCode(HttpStatus.OK.value())
            .extract()

        val setCookieHeaders = response.headers().getValues(HttpHeaders.SET_COOKIE)
        setCookieHeaders.any { it.startsWith("access_token=") } shouldBe true
        setCookieHeaders.any { it.startsWith("refresh_token=") } shouldBe true
        setCookieHeaders.any { it.contains("HttpOnly") } shouldBe true
        setCookieHeaders.any { it.contains("SameSite=Lax") } shouldBe true
    }

    @Test
    fun `access token 쿠키가 유효하면 현재 사용자를 조회한다`() {
        val user = userRepository.save(
            User(
                name = "Cookie User",
                email = "cookie-user@example.com",
                emailVerified = true,
                image = "https://example.com/me.png",
            ),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/api/v1/users/me")
            .then()
            .statusCode(HttpStatus.OK.value())
    }

    @Test
    fun `access token 쿠키가 없으면 인증 실패를 반환한다`() {
        given()
            .get("/api/v1/users/me")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
    }

    @Test
    fun `logout은 session을 폐기하고 access token과 refresh token 쿠키를 만료한다`() {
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

        val response = given()
            .cookie(authProperties.refreshToken.cookie.name, rawRefreshToken)
            .post("/api/v1/auth/logout")
            .then()
            .statusCode(HttpStatus.OK.value())
            .extract()

        val setCookieHeaders = response.headers().getValues(HttpHeaders.SET_COOKIE)
        setCookieHeaders.any {
            it.startsWith("access_token=") && (it.contains("Max-Age=0") || it.contains("max-age=0"))
        } shouldBe true
        setCookieHeaders.any {
            it.startsWith("refresh_token=") && (it.contains("Max-Age=0") || it.contains("max-age=0"))
        } shouldBe true
    }

    @Test
    fun `refresh token이 없으면 인증 실패를 반환한다`() {
        given()
            .post("/api/v1/auth/refresh")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
    }
}
