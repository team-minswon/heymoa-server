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
import org.hamcrest.Matchers.hasItem
import org.junit.jupiter.api.Test

class WorkspaceInvitationControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `초대 생성부터 수락까지 핵심 플로우가 동작한다`() {
        val workspace = saveWorkspace("제품팀")
        val admin = saveUser("관리자", "admin@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)
        val inviteeHome = saveWorkspace("내홈")
        val invitee = saveUser("피초대자", "invitee@example.com", inviteeHome)
        saveMember(inviteeHome, invitee, WorkspaceMemberRole.ADMIN)

        val invitationId =
            given()
                .cookie(cookieName(), accessToken(admin))
                .body(mapOf("email" to "invitee@example.com", "role" to "MEMBER"))
                .post("/v1/workspaces/${workspace.id}/invitations")
                .then()
                .statusCode(201)
                .body("data.status", equalTo("PENDING"))
                .body("data.workspaceId", equalTo(workspace.id))
                .extract()
                .path<String>("data.invitationId")

        val notificationId =
            given()
                .cookie(cookieName(), accessToken(invitee))
                .get("/v1/notifications")
                .then()
                .statusCode(200)
                .body("data.unreadCount", equalTo(1))
                .body("data.notifications[0].invitation.invitationId", equalTo(invitationId))
                .body("data.notifications[0].invitation.status", equalTo("PENDING"))
                .body("data.notifications[0].invitation.workspaceName", equalTo("제품팀"))
                .body("data.notifications[0].invitation.inviterName", equalTo("관리자"))
                .extract()
                .path<String>("data.notifications[0].notificationId")

        given()
            .cookie(cookieName(), accessToken(invitee))
            .put("/v1/notifications/$notificationId/read")
            .then()
            .statusCode(200)
            .body("data.notificationId", equalTo(notificationId))

        given()
            .cookie(cookieName(), accessToken(invitee))
            .post("/v1/invitations/$invitationId/accept")
            .then()
            .statusCode(200)
            .body("data.status", equalTo("ACCEPTED"))

        given()
            .cookie(cookieName(), accessToken(admin))
            .get("/v1/workspaces/${workspace.id}/members")
            .then()
            .statusCode(200)
            .body("data.members.size()", equalTo(2))
            .body("data.members.userId", hasItem(invitee.id))

        given()
            .cookie(cookieName(), accessToken(admin))
            .get("/v1/workspaces/${workspace.id}/invitations")
            .then()
            .statusCode(200)
            .body("data.invitations.size()", equalTo(0))
    }

    private fun saveWorkspace(name: String): Workspace = workspaceJpaRepository.saveAndFlush(Workspace.create(name))

    private fun saveUser(name: String, email: String, defaultWorkspace: Workspace): User =
        userJpaRepository.saveAndFlush(User(name, email, null, requireNotNull(defaultWorkspace.id)))

    private fun saveMember(workspace: Workspace, user: User, role: WorkspaceMemberRole) {
        workspaceMemberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), role),
        )
    }

    private fun accessToken(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))

    private fun cookieName(): String = authProperties.accessToken.cookie.name
}
