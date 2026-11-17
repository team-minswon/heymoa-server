package com.heymoa.support.acceptance

import com.heymoa.project.domain.Project
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.response.ValidatableResponse
import org.springframework.stereotype.Component

@Component
class NoteSteps(
    private val auth: AcceptanceAuth,
    private val 워크스페이스단계: WorkspaceSteps,
    private val fixtures: Fixtures,
    private val noteStore: NoteStore,
) {
    fun 프로젝트를_만든다(워크스페이스: Workspace, 이름: String): Project = fixtures.project(워크스페이스, 이름)

    fun 회의_노트를_준비한다(이름: String, 이메일: String): Pair<User, String> {
        val 사용자 = 워크스페이스단계.사용자를_만든다(이름, 이메일)
        val 제품팀 = 워크스페이스단계.워크스페이스를_만든다("제품팀")
        워크스페이스단계.참여시킨다(제품팀, 사용자, WorkspaceMemberRole.MEMBER)
        return 사용자 to 노트를_만든다(사용자, 프로젝트를_만든다(제품팀, "출시"), "주간 회의")
    }

    fun 노트를_만든다(사용자: User, 프로젝트: Project, 제목: String): String = auth.로그인한(사용자)
        .body(mapOf("title" to 제목))
        .post("/v1/projects/${프로젝트.id}/notes")
        .then()
        .statusCode(201)
        .extract()
        .path("data.noteId")

    fun 노트_목록을_조회한다(사용자: User, 프로젝트: Project): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/projects/${프로젝트.id}/notes")
        .then()

    fun 노트를_조회한다(사용자: User, 노트ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/notes/$노트ID")
        .then()

    fun 노트_제목을_바꾼다(사용자: User, 노트ID: String, 제목: String): ValidatableResponse = auth.로그인한(사용자)
        .body(mapOf("title" to 제목))
        .patch("/v1/notes/$노트ID")
        .then()

    fun 저장된_제목(노트ID: String): String = noteStore.findById(노트ID).orElseThrow().title
}
