package com.heymoa.note.presentation.api

import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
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
import org.junit.jupiter.api.Test
import java.util.UUID

class NoteControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `MEMBER는 노트를 생성하고 목록 상세 수정으로 조회한다`() {
        val fixture = saveFixture()

        val noteId = given()
            .cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("title" to " 주간 회의 "))
            .post("/v1/projects/${fixture.project.id}/notes")
            .then().statusCode(201)
            .body("data.title", equalTo("주간 회의"))
            .extract().path<String>("data.noteId")

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/projects/${fixture.project.id}/notes")
            .then().statusCode(200)
            .body("data.notes[0].noteId", equalTo(noteId))

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/$noteId")
            .then().statusCode(200)
            .body("data.title", equalTo("주간 회의"))

        given().cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("title" to " 변경 "))
            .patch("/v1/notes/$noteId")
            .then().statusCode(200)
            .body("data.title", equalTo("변경"))

        assertThat(noteJpaRepository.findById(noteId).orElseThrow().title).isEqualTo("변경")
    }

    @Test
    fun `다른 워크스페이스 사용자는 노트를 조회할 수 없다`() {
        val owner = saveFixture()
        val outsider = saveFixture()
        val noteId = given().cookie(cookieName(), accessToken(owner.user))
            .body(mapOf("title" to "비공개 회의"))
            .post("/v1/projects/${owner.project.id}/notes")
            .then().statusCode(201).extract().path<String>("data.noteId")

        given().cookie(cookieName(), accessToken(outsider.user))
            .get("/v1/notes/$noteId")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `잘못된 제목과 경로 ID를 거부한다`() {
        val fixture = saveFixture()

        given().cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("title" to "   "))
            .post("/v1/projects/${fixture.project.id}/notes")
            .then().statusCode(400)

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/short")
            .then().statusCode(400)
    }

    @Test
    fun `인증 쿠키가 없으면 노트 조회를 거부한다`() {
        given().get("/v1/notes/0HZX2K7M9Q4AB")
            .then().statusCode(401)
            .body("error.code", equalTo("UNAUTHORIZED"))
    }

    private data class Fixture(val workspace: Workspace, val user: User, val project: Project)

    private fun saveFixture(): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("테스트 사용자", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        workspaceMemberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
        )
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        return Fixture(workspace, user, project)
    }

    private fun accessToken(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))

    private fun cookieName(): String = authProperties.accessToken.cookie.name
}
