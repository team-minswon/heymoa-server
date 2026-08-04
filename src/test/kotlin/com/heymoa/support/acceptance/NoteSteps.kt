package com.heymoa.support.acceptance

import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.response.ValidatableResponse
import org.springframework.stereotype.Component

/** 프로젝트와 노트에 관한 인수 테스트 단계. */
@Component
class NoteSteps(
    private val auth: AcceptanceAuth,
    private val 워크스페이스단계: WorkspaceSteps,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
) {
    // ── 준비 ──────────────────────────────────────────────

    fun 프로젝트를_만든다(워크스페이스: Workspace, 이름: String): Project =
        projectJpaRepository.saveAndFlush(Project.create(requireNotNull(워크스페이스.id), 이름))

    /**
     * 워크스페이스 · 멤버 · 프로젝트를 갖춘 노트 하나. 흐름의 시작점이 노트인 인수 테스트가 쓴다.
     *
     * 노트만 API로 만든다 — 앞의 셋은 **전제**라 DB에 바로 넣고, 노트 생성은 흐름의 첫 걸음이다.
     */
    fun 회의_노트를_준비한다(이름: String, 이메일: String): Pair<User, String> {
        val 사용자 = 워크스페이스단계.사용자를_만든다(이름, 이메일)
        val 제품팀 = 워크스페이스단계.워크스페이스를_만든다("제품팀")
        워크스페이스단계.참여시킨다(제품팀, 사용자, WorkspaceMemberRole.MEMBER)
        return 사용자 to 노트를_만든다(사용자, 프로젝트를_만든다(제품팀, "출시"), "주간 회의")
    }

    // ── 실행 ──────────────────────────────────────────────

    /** 노트를 만들고 생성된 노트 ID를 돌려준다. */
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

    // ── 확인 ──────────────────────────────────────────────

    /** API 응답이 아니라 **저장된 값**을 본다. 흐름 끝에서 실제로 남았는지 확인할 때 쓴다. */
    fun 저장된_제목(노트ID: String): String = noteJpaRepository.findById(노트ID).orElseThrow().title
}
