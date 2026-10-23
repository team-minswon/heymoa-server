package com.heymoa.support.acceptance

import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.response.ValidatableResponse
import org.springframework.stereotype.Component

/**
 * 워크스페이스와 초대에 관한 인수 테스트 단계.
 *
 * **준비(DB 직접 저장)와 실행(API 호출)을 이름으로 가른다** — `~를 만든다`는 준비이고,
 * `~한다`는 실제 HTTP 호출이다. 흐름 테스트에서 무엇이 검증 대상이고 무엇이 전제인지가
 * 읽는 순간 보여야 한다.
 */
@Component
class WorkspaceSteps(private val auth: AcceptanceAuth, private val fixtures: Fixtures) {
    // ── 준비 ──────────────────────────────────────────────

    fun 워크스페이스를_만든다(이름: String): Workspace = fixtures.workspace(이름)

    /**
     * 자기 워크스페이스를 가진 사용자를 만들고 그 워크스페이스의 ADMIN으로 넣는다.
     *
     * **`Fixtures.user` 로 통째 위임하지 않는다** — 개인 홈 워크스페이스와 그 ADMIN 참여가
     * 사라진다. 세 줄이 각각 조각으로 내려갔을 뿐 이 조합은 여기에만 있다.
     */
    fun 사용자를_만든다(이름: String, 이메일: String): User {
        val 개인_워크스페이스 = 워크스페이스를_만든다("$이름 홈")
        val 사용자 = fixtures.user(이름, 이메일)
        참여시킨다(개인_워크스페이스, 사용자, WorkspaceMemberRole.ADMIN)
        return 사용자
    }

    fun 참여시킨다(워크스페이스: Workspace, 사용자: User, 역할: WorkspaceMemberRole) {
        fixtures.member(워크스페이스, 사용자, 역할)
    }

    // ── 실행 ──────────────────────────────────────────────

    /** 초대를 보내고 생성된 초대 ID를 돌려준다. */
    fun 초대한다(초대자: User, 워크스페이스: Workspace, 이메일: String, 역할: WorkspaceMemberRole): String = auth.로그인한(초대자)
        .body(mapOf("email" to 이메일, "role" to 역할.name))
        .post("/v1/workspaces/${워크스페이스.id}/invitations")
        .then()
        .statusCode(201)
        .extract()
        .path("data.invitationId")

    fun 초대를_수락한다(피초대자: User, 초대ID: String): ValidatableResponse = auth.로그인한(피초대자)
        .post("/v1/invitations/$초대ID/accept")
        .then()

    /** 초대 이메일 링크의 토큰으로 수락한다 — 미가입자가 가입 후 합류하는 경로(APP-148). */
    fun 토큰으로_초대를_수락한다(피초대자: User, 토큰: String): ValidatableResponse = auth.로그인한(피초대자)
        .body(mapOf("token" to 토큰))
        .post("/v1/invitations/accept-by-token")
        .then()

    fun 멤버를_조회한다(사용자: User, 워크스페이스: Workspace): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/workspaces/${워크스페이스.id}/members")
        .then()

    fun 초대_목록을_조회한다(사용자: User, 워크스페이스: Workspace): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/workspaces/${워크스페이스.id}/invitations")
        .then()

    fun 역할을_바꾼다(관리자: User, 워크스페이스: Workspace, 대상: User, 역할: WorkspaceMemberRole) {
        auth.로그인한(관리자)
            .body(mapOf("role" to 역할.name))
            .patch("/v1/workspaces/${워크스페이스.id}/members/${대상.id}")
            .then()
            .statusCode(204)
    }

    fun 추방한다(관리자: User, 워크스페이스: Workspace, 대상: User) {
        auth.로그인한(관리자)
            .delete("/v1/workspaces/${워크스페이스.id}/members/${대상.id}")
            .then()
            .statusCode(204)
    }

    fun 나간다(사용자: User, 워크스페이스: Workspace) {
        auth.로그인한(사용자)
            // 확인으로 입력한 워크스페이스 이름을 본문에 싣는다(PRO-69)
            .contentType("application/json")
            .body(mapOf("workspaceName" to 워크스페이스.name))
            .delete("/v1/workspaces/${워크스페이스.id}/members/me")
            .then()
            .statusCode(204)
    }
}
