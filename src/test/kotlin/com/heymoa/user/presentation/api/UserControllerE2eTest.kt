package com.heymoa.user.presentation.api

import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.support.AbstractE2eTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasKey
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test

class UserControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `인증 사용자는 자신의 정보를 조회한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User(
                "홍길동",
                "me@example.com",
                "https://cdn.heymoa.com/profiles/member.png",
                requireNotNull(workspace.id),
            ),
        )

        given()
            .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken(requireNotNull(user.id)))
            .get("/v1/users/me")
            .then()
            .statusCode(200)
            .body("data.userId", equalTo(user.id))
            .body("data.name", equalTo("홍길동"))
            .body("data.email", equalTo("me@example.com"))
            .body("data.image", equalTo("https://cdn.heymoa.com/profiles/member.png"))
    }

    @Test
    fun `프로필 이미지가 없으면 null 필드를 반환한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("홍길동", "without-image@example.com", null, requireNotNull(workspace.id)),
        )

        given()
            .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken(requireNotNull(user.id)))
            .get("/v1/users/me")
            .then()
            .statusCode(200)
            .body("data", hasKey("image"))
            .body("data.image", nullValue())
    }

    @Test
    fun `토큰의 사용자가 존재하지 않으면 찾을 수 없음으로 응답한다`() {
        given()
            .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken("0HZX2K7M9Q4AC"))
            .get("/v1/users/me")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("USER_NOT_FOUND"))
    }

    @Test
    fun `인증 쿠키가 없으면 현재 사용자 조회를 거부한다`() {
        given()
            .get("/v1/users/me")
            .then()
            .statusCode(401)
            .body("error.code", equalTo("UNAUTHORIZED"))
    }
}
