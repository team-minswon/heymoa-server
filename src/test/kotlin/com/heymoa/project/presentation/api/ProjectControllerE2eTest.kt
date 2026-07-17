package com.heymoa.project.presentation.api

import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractE2eTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import java.util.*

class ProjectControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `MEMBER는 프로젝트를 생성하고 수정한다`() {
        val fixture = saveFixture(WorkspaceMemberRole.MEMBER)

        val projectId = given()
            .cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("name" to " 제품 출시 ", "description" to " 맥락 "))
            .post("/v1/workspaces/${fixture.workspace.id}/projects")
            .then()
            .statusCode(201)
            .body("data.name", equalTo("제품 출시"))
            .body("data.description", equalTo("맥락"))
            .extract().path<String>("data.projectId")

        given()
            .cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf<String, Any?>("name" to "변경", "description" to null))
            .put("/v1/workspaces/${fixture.workspace.id}/projects/$projectId")
            .then()
            .statusCode(200)
            .body("data.name", equalTo("변경"))
            .body("data.description", nullValue())
    }

    @Test
    fun `ADMIN은 프로젝트를 삭제한다`() {
        val fixture = saveFixture(WorkspaceMemberRole.ADMIN)
        val project = saveProject(fixture.workspace, "삭제 대상")

        given()
            .cookie(cookieName(), accessToken(fixture.user))
            .delete("/v1/workspaces/${fixture.workspace.id}/projects/${project.id}")
            .then()
            .statusCode(204)

        assertThat(projectJpaRepository.existsById(requireNotNull(project.id))).isFalse()
    }

    @Test
    fun `OWNER는 프로젝트를 삭제한다`() {
        val fixture = saveFixture(WorkspaceMemberRole.OWNER)
        val project = saveProject(fixture.workspace, "소유자 삭제 대상")

        given()
            .cookie(cookieName(), accessToken(fixture.user))
            .delete("/v1/workspaces/${fixture.workspace.id}/projects/${project.id}")
            .then()
            .statusCode(204)

        assertThat(projectJpaRepository.existsById(requireNotNull(project.id))).isFalse()
    }

    @Test
    fun `노트가 있는 프로젝트는 삭제할 수 없다`() {
        val fixture = saveFixture(WorkspaceMemberRole.ADMIN)
        val project = saveProject(fixture.workspace, "삭제 대상")
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))

        given()
            .cookie(cookieName(), accessToken(fixture.user))
            .delete("/v1/workspaces/${fixture.workspace.id}/projects/${project.id}")
            .then()
            .statusCode(409)
            .body("error.code", equalTo("PROJECT_HAS_NOTES"))

        assertThat(projectJpaRepository.existsById(requireNotNull(project.id))).isTrue()
        assertThat(noteJpaRepository.existsById(requireNotNull(note.id))).isTrue()
    }

    @Test
    fun `MEMBER는 프로젝트를 삭제할 수 없다`() {
        val fixture = saveFixture(WorkspaceMemberRole.MEMBER)
        val project = saveProject(fixture.workspace, "삭제 대상")

        given()
            .cookie(cookieName(), accessToken(fixture.user))
            .delete("/v1/workspaces/${fixture.workspace.id}/projects/${project.id}")
            .then()
            .statusCode(403)
            .body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
    }

    @Test
    fun `멤버는 프로젝트 목록과 상세를 조회한다`() {
        val fixture = saveFixture(WorkspaceMemberRole.MEMBER)
        val first = saveProject(fixture.workspace, "첫 프로젝트")
        val latest = saveProject(fixture.workspace, "최신 프로젝트")

        given()
            .cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/workspaces/${fixture.workspace.id}/projects")
            .then()
            .statusCode(200)
            .body("data.projects[0].projectId", equalTo(latest.id))
            .body("data.projects[1].projectId", equalTo(first.id))

        given()
            .cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/workspaces/${fixture.workspace.id}/projects/${first.id}")
            .then()
            .statusCode(200)
            .body("data.name", equalTo("첫 프로젝트"))
    }

    @Test
    fun `비멤버에게 워크스페이스 존재를 숨긴다`() {
        val target = workspaceJpaRepository.saveAndFlush(Workspace.create("대상"))
        val outsider = saveFixture(WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(outsider.user))
            .get("/v1/workspaces/${target.id}/projects")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `다른 워크스페이스의 프로젝트 조합을 찾을 수 없음으로 처리한다`() {
        val member = saveFixture(WorkspaceMemberRole.MEMBER)
        val otherWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("다른 팀"))
        val otherProject = saveProject(otherWorkspace, "노출 금지")

        given()
            .cookie(cookieName(), accessToken(member.user))
            .get("/v1/workspaces/${member.workspace.id}/projects/${otherProject.id}")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("PROJECT_NOT_FOUND"))
    }

    @Test
    fun `잘못된 프로젝트 입력과 경로 ID를 거부한다`() {
        val fixture = saveFixture(WorkspaceMemberRole.MEMBER)

        given()
            .cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("name" to "   ", "description" to "가".repeat(1_001)))
            .post("/v1/workspaces/${fixture.workspace.id}/projects")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))

        given()
            .cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/workspaces/123456789012/projects")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    @Test
    fun `인증 쿠키가 없으면 프로젝트 조회를 거부한다`() {
        given()
            .get("/v1/workspaces/0HZX2K7M9Q4AB/projects")
            .then()
            .statusCode(401)
            .body("error.code", equalTo("UNAUTHORIZED"))
    }

    private data class Fixture(val workspace: Workspace, val user: User)

    private fun saveFixture(role: WorkspaceMemberRole): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("테스트 사용자", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        workspaceMemberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), role),
        )
        return Fixture(workspace, user)
    }

    private fun saveProject(workspace: Workspace, name: String): Project = projectJpaRepository.saveAndFlush(
        Project.create(requireNotNull(workspace.id), name),
    )

    private fun accessToken(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))

    private fun cookieName(): String = authProperties.accessToken.cookie.name
}
