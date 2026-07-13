package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.RefreshTokenGenerator
import com.heymoa.auth.domain.Session
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.support.AbstractE2eTest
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

class AuthControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val sessionJpaRepository: SessionJpaRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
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
    fun `리프레시 쿠키가 없으면 잘못된 요청으로 응답한다`() {
        given()
            .post("/v1/auth/refresh")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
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
