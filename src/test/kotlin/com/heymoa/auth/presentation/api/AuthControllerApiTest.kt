package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.RefreshTokenGenerator
import com.heymoa.auth.domain.Session
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.support.AbstractApiTest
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
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val sessionJpaRepository: SessionJpaRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
) : AbstractApiTest() {
    @Test
    fun `유효한 리프레시 쿠키는 세션을 회전하고 인증 쿠키를 다시 발급한다`() {
        val user = saveUser("refresh@example.com")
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
        val user = saveUser("grace@example.com")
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
        val user = saveUser("logout@example.com")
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

    private fun saveUser(email: String): User {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("인증 테스트"))
        return userJpaRepository.saveAndFlush(
            User("테스트 사용자", email, null, requireNotNull(workspace.id)),
        )
    }
}
