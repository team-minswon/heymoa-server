package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.RefreshTokenGenerator
import com.heymoa.auth.domain.Session
import com.heymoa.auth.infra.persistence.SessionEntity
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.infra.persistence.UserJpaRepository
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import java.time.Instant
import java.time.temporal.ChronoUnit

class AuthSessionApiTest(
    private val fixtures: Fixtures,
    private val sessions: SessionJpaRepository,
    private val users: UserJpaRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
    private val jwtEncoder: JwtEncoder,
) : AbstractApiTest() {
    private val refreshCookieName get() = authProperties.refreshToken.cookie.name

    @Test
    fun `쿠키 없는 방문과 Bearer 헤더만 있는 방문은 쿠키를 쓰지 않는 익명 응답입니다`() {
        val user = fixtures.user()
        for (request in listOf(given(), given().header(HttpHeaders.AUTHORIZATION, "Bearer ${accessToken(user)}"))) {
            val response = request.get("/v1/auth/session").then().statusCode(200)
                .body("data.state", equalTo("anonymous")).extract().response()
            assertThat(response.jsonPath().getMap<String, Any>("data")).doesNotContainKey("user")
            assertThat(response.header(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store")
            assertThat(response.headers.getValues(HttpHeaders.SET_COOKIE)).isEmpty()
        }
    }

    @Test
    fun `유효 access는 현재 사용자를 반환하고 refresh 세션을 변경하지 않습니다`() {
        val user = fixtures.user("로그인 사용자", "session@example.com")
        val before = sessions.saveAndFlush(
            // DB 는 마이크로초까지 저장합니다. 나노초 시계 값을 그대로 쓰면 다시 읽은 값과 저장 정밀도만큼 어긋납니다
            SessionEntity.from(
                Session.create(
                    requireNotNull(user.id),
                    refreshTokenGenerator.hash("refresh"),
                    Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.MICROS),
                ),
            ),
        )
        val response = given().cookie(cookieName(), accessToken(user)).cookie(refreshCookieName, "refresh")
            .get("/v1/auth/session").then().statusCode(200)
            .body("data.state", equalTo("authenticated"))
            .body("data.user.userId", equalTo(user.id))
            .body("data.user.name", equalTo("로그인 사용자"))
            .body("data.user.email", equalTo("session@example.com"))
            .extract().response()
        assertThat(response.headers.getValues(HttpHeaders.SET_COOKIE)).isEmpty()
        val after = sessions.findById(requireNotNull(before.id)).orElseThrow()
        assertThat(after.expiresAt).isEqualTo(before.expiresAt)
        assertThat(after.token).isEqualTo(before.token)
        assertThat(after.revokedAt).isEqualTo(before.revokedAt)
        assertThat(after.ipAddress).isEqualTo(before.ipAddress)
        assertThat(after.userAgent).isEqualTo(before.userAgent)
    }

    @Test
    fun `만료와 불량 access는 실재하지 않는 refresh도 후보로만 반환합니다`() {
        val now = Instant.now()
        val expired = jwtEncoder.encode(
            JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder()
                    .subject("expired-user").issuedAt(now.minusSeconds(3600)).expiresAt(now.minusSeconds(600)).build(),
            ),
        ).tokenValue
        for (token in listOf("x.y.z", expired)) {
            given().cookie(cookieName(), token).get("/v1/auth/session").then()
                .statusCode(200).body("data.state", equalTo("anonymous"))
            val response = given().cookie(cookieName(), token).cookie(refreshCookieName, "not-a-session")
                .get("/v1/auth/session").then().statusCode(200)
                .body("data.state", equalTo("refresh_required")).extract().response()
            assertThat(response.jsonPath().getMap<String, Any>("data")).doesNotContainKey("user")
            assertThat(response.headers.getValues(HttpHeaders.SET_COOKIE)).isEmpty()
        }
        assertThat(sessions.count()).isZero()
    }

    @Test
    fun `삭제된 사용자 토큰은 refresh 후보로 복구하지 않습니다`() {
        val user = fixtures.user()
        val token = accessToken(user)
        users.deleteById(requireNotNull(user.id))
        given().cookie(cookieName(), token).cookie(refreshCookieName, "refresh").get("/v1/auth/session")
            .then().statusCode(200).body("data.state", equalTo("anonymous"))
    }

    @Test
    fun `탐침의 다른 메서드와 경로 및 기존 보호 API는 여전히 인증을 요구합니다`() {
        given().post("/v1/auth/session").then().statusCode(401)
        given().get("/v1/auth/session/").then().statusCode(401)
        given().cookie(cookieName(), "x.y.z").get("/v1/users/me").then().statusCode(401)
        given().post("/v1/auth/refresh").then().statusCode(401).body("error.code", equalTo("INVALID_REFRESH_TOKEN"))
    }
}
