package com.heymoa.workspace.presentation.api

import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.support.AbstractE2eTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

class WorkspaceControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `참여 워크스페이스 목록을 기본값 우선으로 조회한다`() {
        val defaultWorkspace = saveWorkspace("기본 워크스페이스")
        val otherWorkspace = saveWorkspace("다른 워크스페이스", "회의 기록")
        val user = saveUser("홍길동", "list@example.com", defaultWorkspace)
        saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)
        saveMember(otherWorkspace, user, WorkspaceMemberRole.MEMBER)

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/workspaces")
            .then()
            .statusCode(200)
            .body("data.workspaces[0].workspaceId", equalTo(defaultWorkspace.id))
            .body("data.workspaces[0].role", equalTo("ADMIN"))
            .body("data.workspaces[0].isDefault", equalTo(true))
            .body("data.workspaces[1].workspaceId", equalTo(otherWorkspace.id))
    }

    @Test
    fun `참여 워크스페이스를 기본값으로 변경한다`() {
        val defaultWorkspace = saveWorkspace("기본 워크스페이스")
        val otherWorkspace = saveWorkspace("다른 워크스페이스")
        val user = saveUser("홍길동", "default@example.com", defaultWorkspace)
        saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)
        saveMember(otherWorkspace, user, WorkspaceMemberRole.MEMBER)

        given()
            .cookie(cookieName(), accessToken(user))
            .body(mapOf("workspaceId" to otherWorkspace.id))
            .put("/v1/users/me/default-workspace")
            .then()
            .statusCode(200)
            .body("data.workspaceId", equalTo(otherWorkspace.id))
    }

    @Test
    fun `ADMIN은 워크스페이스 정보를 변경한다`() {
        val workspace = saveWorkspace("기존 이름")
        val admin = saveUser("관리자", "admin@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(admin))
            .body(mapOf("name" to "제품팀", "description" to "회의 기록"))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(200)
            .body("data.name", equalTo("제품팀"))
            .body("data.description", equalTo("회의 기록"))
    }

    @Test
    fun `MEMBER는 워크스페이스 정보를 변경할 수 없다`() {
        val workspace = saveWorkspace("기존 이름")
        val member = saveUser("멤버", "member@example.com", workspace)
        saveMember(workspace, member, WorkspaceMemberRole.MEMBER)

        given()
            .cookie(cookieName(), accessToken(member))
            .body(mapOf<String, Any?>("name" to "제품팀", "description" to null))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(403)
            .body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
    }

    @Test
    fun `비멤버에게 워크스페이스 존재를 숨긴다`() {
        val workspace = saveWorkspace("기존 이름")
        val outsiderWorkspace = saveWorkspace("외부 사용자 기본")
        val outsider = saveUser("외부 사용자", "outsider@example.com", outsiderWorkspace)
        saveMember(outsiderWorkspace, outsider, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(outsider))
            .body(mapOf<String, Any?>("name" to "제품팀", "description" to null))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `빈 워크스페이스 이름을 거부한다`() {
        val workspace = saveWorkspace("기존 이름")
        val admin = saveUser("관리자", "blank-name@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(admin))
            .body(mapOf<String, Any?>("name" to "   ", "description" to null))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    @Test
    fun `천 자를 넘는 워크스페이스 설명을 거부한다`() {
        val workspace = saveWorkspace("기존 이름")
        val admin = saveUser("관리자", "long-description@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(admin))
            .body(mapOf("name" to "제품팀", "description" to "가".repeat(1_001)))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    @Test
    fun `공백 제거 후 길이 제한 이내인 워크스페이스 정보를 허용한다`() {
        val workspace = saveWorkspace("기존 이름")
        val admin = saveUser("관리자", "trimmed-boundary@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)
        val name = "가".repeat(100)
        val description = "나".repeat(1_000)

        given()
            .cookie(cookieName(), accessToken(admin))
            .body(mapOf("name" to " $name ", "description" to " $description "))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(200)
            .body("data.name", equalTo(name))
            .body("data.description", equalTo(description))
    }

    private fun saveWorkspace(name: String, description: String? = null): Workspace =
        workspaceJpaRepository.saveAndFlush(Workspace.create(name, description))

    private fun saveUser(name: String, email: String, defaultWorkspace: Workspace): User =
        userJpaRepository.saveAndFlush(
            User(name, email, null, requireNotNull(defaultWorkspace.id)),
        )

    private fun saveMember(workspace: Workspace, user: User, role: WorkspaceMemberRole) {
        workspaceMemberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), role),
        )
    }

    private fun accessToken(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))

    private fun cookieName(): String = authProperties.accessToken.cookie.name
}
