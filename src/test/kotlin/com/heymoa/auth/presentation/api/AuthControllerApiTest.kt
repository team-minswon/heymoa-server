package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.RefreshTokenGenerator
import com.heymoa.auth.domain.Session
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import java.time.Instant

class AuthControllerApiTest(
    private val fixtures: Fixtures,
    private val sessionJpaRepository: SessionJpaRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
) : AbstractApiTest() {
    @Test
    fun `유효한 리프레시 쿠키는 세션을 회전하고 인증 쿠키를 다시 발급한다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "refresh-raw-token"
        val session = sessionJpaRepository.saveAndFlush(
            Session(
                userId = requireNotNull(user.id),
                token = refreshTokenGenerator.hash(rawToken),
                expiresAt = Instant.now().plusSeconds(3_600),
            ),
        )

        val cookies = given()
            .cookie(authProperties.refreshToken.cookie.name, rawToken)
            .header(HttpHeaders.USER_AGENT, "test-agent")
            .post("/v1/auth/refresh")
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies).anyMatch { it.startsWith("${authProperties.accessToken.cookie.name}=") }
        assertThat(cookies).anyMatch { it.startsWith("${authProperties.refreshToken.cookie.name}=") }
        val rotated = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(rotated.token).isNotEqualTo(refreshTokenGenerator.hash(rawToken))
        assertThat(rotated.userAgent).isEqualTo("test-agent")
    }

    @Test
    fun `회전 유예 안에서는 직전 리프레시 쿠키로도 access token을 받는다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "grace-raw-token"
        sessionJpaRepository.saveAndFlush(
            Session(
                userId = requireNotNull(user.id),
                token = refreshTokenGenerator.hash(rawToken),
                expiresAt = Instant.now().plusSeconds(3_600),
            ),
        )
        val refreshCookieName = authProperties.refreshToken.cookie.name

        // 첫 요청이 회전을 이긴다.
        given()
            .cookie(refreshCookieName, rawToken)
            .post("/v1/auth/refresh")
            .then()
            .statusCode(200)

        // 같은(=이미 회전된) 토큰을 든 두 번째 요청. 경쟁에서 진 탭이 이 경로로 온다.
        val cookies = given()
            .cookie(refreshCookieName, rawToken)
            .post("/v1/auth/refresh")
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies).anyMatch { it.startsWith("${authProperties.accessToken.cookie.name}=") }
        // 리프레시 쿠키를 안 덮어야 이긴 쪽이 심은 새 토큰이 살아남는다.
        assertThat(cookies).noneMatch { it.startsWith("$refreshCookieName=") }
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
    fun `로그아웃은 세션을 폐기하고 인증 쿠키를 만료한다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "logout-raw-token"
        val session = sessionJpaRepository.saveAndFlush(
            Session(
                userId = requireNotNull(user.id),
                token = refreshTokenGenerator.hash(rawToken),
                expiresAt = Instant.now().plusSeconds(3_600),
            ),
        )

        val cookies = given()
            .cookie(authProperties.refreshToken.cookie.name, rawToken)
            .post("/v1/auth/logout")
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().revokedAt).isNotNull()
        assertThat(cookies).hasSize(2).allMatch { it.contains("Max-Age=0") }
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
    fun `유예를 넘긴 직전 리프레시 쿠키도 복구 기한 안이면 새 쿠키 쌍을 받는다`() {
        val user = fixtures.user("테스트 사용자")
        val staleRaw = "stale-raw-token"
        val undeliveredRaw = "undelivered-raw-token"
        // 회전은 됐지만 그 응답이 브라우저에 닿지 않았고, 유예 60초도 지났다.
        val session = sessionJpaRepository.saveAndFlush(
            Session(
                userId = requireNotNull(user.id),
                token = refreshTokenGenerator.hash(staleRaw),
                expiresAt = Instant.now().plusSeconds(3_600),
            ).apply {
                rotate(
                    token = refreshTokenGenerator.hash(undeliveredRaw),
                    expiresAt = Instant.now().plusSeconds(3_600),
                    previousTokenExpiresAt = Instant.now().minusSeconds(1),
                    previousTokenHealUntil = Instant.now().plusSeconds(3_600),
                    ipAddress = null,
                    userAgent = null,
                )
            },
        )

        val cookies = given()
            .cookie(authProperties.refreshToken.cookie.name, staleRaw)
            .post("/v1/auth/refresh")
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies).anyMatch { it.startsWith("${authProperties.accessToken.cookie.name}=") }
        assertThat(cookies).anyMatch { it.startsWith("${authProperties.refreshToken.cookie.name}=") }
        val healed = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(healed.token).isNotEqualTo(refreshTokenGenerator.hash(undeliveredRaw))
        // 클라이언트가 실제로 든 토큰은 그대로 직전 토큰이다 — 이 응답도 유실되면 같은 자리로 온다.
        assertThat(healed.previousToken).isEqualTo(refreshTokenGenerator.hash(staleRaw))
    }

    @Test
    fun `깨진 access 쿠키가 같이 와도 리프레시는 된다`() {
        val user = fixtures.user("테스트 사용자")
        val rawToken = "refresh-with-broken-access"
        sessionJpaRepository.saveAndFlush(
            Session(
                userId = requireNotNull(user.id),
                token = refreshTokenGenerator.hash(rawToken),
                expiresAt = Instant.now().plusSeconds(3_600),
            ),
        )

        given()
            .cookie(authProperties.refreshToken.cookie.name, rawToken)
            .cookie(authProperties.accessToken.cookie.name, "x.y.z")
            .post("/v1/auth/refresh")
            .then()
            .statusCode(200)
    }
}
