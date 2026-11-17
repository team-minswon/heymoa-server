package com.heymoa.support.acceptance

import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.response.ValidatableResponse
import org.springframework.stereotype.Component

@Component
class WorkspaceSteps(private val auth: AcceptanceAuth, private val fixtures: Fixtures) {
    fun 워크스페이스를_만든다(이름: String): Workspace = fixtures.workspace(이름)

    fun 사용자를_만든다(이름: String, 이메일: String): User {
        val 개인_워크스페이스 = 워크스페이스를_만든다("$이름 홈")
        val 사용자 = fixtures.user(이름, 이메일)
        참여시킨다(개인_워크스페이스, 사용자, WorkspaceMemberRole.ADMIN)
        return 사용자
    }

    fun 참여시킨다(워크스페이스: Workspace, 사용자: User, 역할: WorkspaceMemberRole) {
        fixtures.member(워크스페이스, 사용자, 역할)
    }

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
            .contentType("application/json")
            .body(mapOf("workspaceName" to 워크스페이스.name))
            .delete("/v1/workspaces/${워크스페이스.id}/members/me")
            .then()
            .statusCode(204)
    }
}
