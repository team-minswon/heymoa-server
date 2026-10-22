package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.RefreshTokenGenerator
import com.heymoa.auth.domain.Session
import com.heymoa.auth.infra.persistence.SessionEntity
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import java.time.Duration
import java.time.Instant

class AuthControllerApiTest(
    private val fixtures: Fixtures,
    private val sessionJpaRepository: SessionJpaRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
) : AbstractApiTest() {
    private val refreshCookieName get() = authProperties.refreshToken.cookie.name
    private val accessCookieName get() = authProperties.accessToken.cookie.name

    private fun refresh(rawToken: String) = given()
        .cookie(refreshCookieName, rawToken)
        .header(HttpHeaders.USER_AGENT, "test-agent")
        .post("/v1/auth/refresh")

    private fun List<String>.refreshCookie() = first { it.startsWith("$refreshCookieName=") }

    private fun String.cookieValue() = substringAfter("=").substringBefore(";")

    private fun String.maxAge() = substringAfter("Max-Age=").substringBefore(";").toLong()

    private fun sessionOf(user: com.heymoa.user.domain.User, rawToken: String, previousRaw: String? = null) =
        sessionJpaRepository.saveAndFlush(
            SessionEntity.from(
                Session.create(
                    userId = requireNotNull(user.id),
                    token = refreshTokenGenerator.hash(rawToken),
                    expiresAt = Instant.now().plusSeconds(3_600),
                    previousToken = previousRaw?.let { refreshTokenGenerator.hash(it) },
                ),
            ),
        )

    @Test
    fun `긴 브라우저 정보로 세션을 갱신해도 잘리지 않고 저장한다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "long-browser-refresh"
        val session = sessionOf(user, rawToken)
        val userAgent = "Instagram Android ".repeat(200) + "1.0"

        given()
            .cookie(refreshCookieName, rawToken)
            .header(HttpHeaders.USER_AGENT, userAgent)
            .post("/v1/auth/refresh")
            .then()
            .statusCode(200)

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().userAgent)
            .isEqualTo(userAgent)
    }

    @Test
    fun `유효한 리프레시 쿠키는 같은 값의 리프레시 쿠키를 남은 수명으로 다시 내리고 access 쿠키를 새로 발급한다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "refresh-raw-token"
        val session = sessionOf(user, rawToken)

        val cookies = refresh(rawToken)
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies).anyMatch { it.startsWith("$accessCookieName=") }
        val refreshCookie = cookies.refreshCookie()
        // 값은 그대로다. 이 응답이 브라우저에 닿지 않아도 브라우저가 든 쿠키는 여전히 이 세션이다.
        assertThat(refreshCookie.cookieValue()).isEqualTo(rawToken)
        // 브라우저 쿠키의 수명이 DB 슬라이딩과 같이 밀린다.
        assertThat(refreshCookie.maxAge()).isGreaterThan(Duration.ofDays(29).seconds)
        val extended = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(extended.token).isEqualTo(refreshTokenGenerator.hash(rawToken))
        assertThat(extended.expiresAt).isAfter(Instant.now().plus(Duration.ofDays(29)))
        assertThat(extended.userAgent).isEqualTo("test-agent")
    }

    /**
     * **밸브가 진짜로 도는지**를 본다. 앱은 `remoteAddr` 만 읽으므로, 이 검사가 초록이려면
     * 톰캣 `RemoteIpValve` 가 `X-Forwarded-For` 를 오른쪽부터 신뢰 프록시(여기선 루프백)를
     * 떼고 남는 주소로 `remoteAddr` 를 바꿔 놓아야 한다. `forward-headers-strategy` 가 빠지면
     * 저장되는 값이 `127.0.0.1` 이 되어 빨개진다.
     *
     * 첫 항목 `1.2.3.4` 는 클라이언트가 붙인 위조값이다 -- 프록시는 뒤에 덧붙이므로 진짜
     * 주소는 오른쪽 것이다.
     */
    @Test
    fun `위조된 X-Forwarded-For 를 보내도 프록시가 덧붙인 주소가 세션에 남는다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "refresh-raw-token"
        val session = sessionOf(user, rawToken)

        given()
            .cookie(refreshCookieName, rawToken)
            .header(HttpHeaders.USER_AGENT, "test-agent")
            .header("X-Forwarded-For", "1.2.3.4, 203.0.113.7")
            .post("/v1/auth/refresh")
            .then()
            .statusCode(200)

        val extended = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(extended.ipAddress).isEqualTo("203.0.113.7")
    }

    @Test
    fun `리프레시 응답을 잃어도 같은 쿠키로 다시 받는다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "lost-response-token"
        sessionOf(user, rawToken)

        // 첫 응답은 브라우저에 닿지 않았다고 치고, 브라우저는 같은 쿠키로 다시 온다.
        refresh(rawToken).then().statusCode(200)
        val cookies = refresh(rawToken)
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies.refreshCookie().cookieValue()).isEqualTo(rawToken)
    }

    @Test
    fun `배포 전 회전으로 남은 직전 토큰도 같은 값으로 이어 쓴다`() {
        val user = fixtures.user("테스트 사용자")
        val currentRaw = "undelivered-current"
        val staleRaw = "stale-previous"
        val session = sessionOf(user, currentRaw, previousRaw = staleRaw)

        val cookies = refresh(staleRaw)
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies.refreshCookie().cookieValue()).isEqualTo(staleRaw)
        val kept = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        // 이 브라우저가 든 것은 직전 값이다. 별칭을 거두지 않는다.
        assertThat(kept.previousToken).isEqualTo(refreshTokenGenerator.hash(staleRaw))
        assertThat(kept.token).isEqualTo(refreshTokenGenerator.hash(currentRaw))
    }

    @Test
    fun `현재 토큰이 다녀간 뒤에도 직전 토큰으로 같은 값을 다시 받는다`() {
        val user = fixtures.user("테스트 사용자")
        val currentRaw = "delivered-current"
        val staleRaw = "in-flight-previous"
        val session = sessionOf(user, currentRaw, previousRaw = staleRaw)

        refresh(currentRaw).then().statusCode(200)

        // 현재 값이 심기기 전에 다른 탭이 보낸 요청이 뒤늦게 도착한다. 별칭을 지웠다면 여기서 로그아웃이다.
        val cookies = refresh(staleRaw)
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)
        assertThat(cookies.refreshCookie().cookieValue()).isEqualTo(staleRaw)
        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().previousToken)
            .isEqualTo(refreshTokenGenerator.hash(staleRaw))
    }

    @Test
    fun `리프레시 쿠키가 없으면 인증 실패로 응답한다`() {
        given()
            .post("/v1/auth/refresh")
            .then()
            .statusCode(401)
            .body("error.code", equalTo("INVALID_REFRESH_TOKEN"))
    }

    @Test
    fun `로그아웃한 세션은 같은 쿠키로 다시 갱신할 수 없다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "logout-raw-token"
        val session = sessionOf(user, rawToken)

        val cookies = given()
            .cookie(refreshCookieName, rawToken)
            .post("/v1/auth/logout")
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().revokedAt).isNotNull()
        assertThat(cookies).hasSize(2).allMatch { it.contains("Max-Age=0") }
        refresh(rawToken)
            .then()
            .statusCode(401)
            .body("error.code", equalTo("INVALID_REFRESH_TOKEN"))
    }

    @Test
    fun `리프레시 쿠키가 없어도 로그아웃은 멱등 성공한다`() {
        given()
            .post("/v1/auth/logout")
            .then()
            .statusCode(200)
            .body("success", equalTo(true))
    }

    @Test
    fun `깨진 access 쿠키가 같이 와도 리프레시는 된다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "refresh-with-broken-access"
        sessionOf(user, rawToken)

        given()
            .cookie(refreshCookieName, rawToken)
            .cookie(accessCookieName, "x.y.z")
            .post("/v1/auth/refresh")
            .then()
            .statusCode(200)
    }
}
