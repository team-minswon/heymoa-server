package com.heymoa.workspace.presentation.api

import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.support.AbstractE2eTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.RecordingInvitationEmailSenderConfig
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
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Import
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

@Import(RecordingInvitationEmailSenderConfig::class)
class WorkspaceInvitationControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
    private val recordingSender: RecordingInvitationEmailSender,
    @Qualifier("invitationEmailExecutor") private val emailExecutor: ThreadPoolTaskExecutor,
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

    @Test
    fun `미가입자 초대 이메일 링크로 가입 후 합류하는 플로우가 동작한다`() {
        val workspace = saveWorkspace("제품팀")
        val admin = saveUser("관리자", "admin2@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)
        // 앞선 테스트가 큐에 남긴 발송이 reset 뒤에 도착해 엉뚱한 토큰을 집어가지 않게 먼저 비운다
        awaitExecutorIdle()
        recordingSender.reset()

        // 1) 미가입 이메일 초대 — 유저가 없어도 201
        given()
            .cookie(cookieName(), accessToken(admin))
            .body(mapOf("email" to "stranger@example.com", "role" to "MEMBER"))
            .post("/v1/workspaces/${workspace.id}/invitations")
            .then()
            .statusCode(201)
            .body("data.status", equalTo("PENDING"))

        // 2) 발송된 이메일에서 토큰 추출 (원본은 DB에 없다 — 링크가 유일한 통로)
        val token = awaitSentEmail().acceptUrl.substringAfter("token=")

        // 3) 초대받은 사람이 가입 (구글 OAuth 자동 가입을 저장으로 대체)
        val strangerHome = saveWorkspace("낯선이홈")
        val stranger = saveUser("낯선이", "stranger@example.com", strangerHome)
        saveMember(strangerHome, stranger, WorkspaceMemberRole.ADMIN)

        // 4) 토큰으로 수락 → 멤버 합류
        given()
            .cookie(cookieName(), accessToken(stranger))
            .body(mapOf("token" to token))
            .post("/v1/invitations/accept-by-token")
            .then()
            .statusCode(200)
            .body("data.status", equalTo("ACCEPTED"))
            .body("data.workspaceId", equalTo(workspace.id))

        // 5) 멤버 목록에 등장
        given()
            .cookie(cookieName(), accessToken(admin))
            .get("/v1/workspaces/${workspace.id}/members")
            .then()
            .statusCode(200)
            .body("data.members.userId", hasItem(stranger.id))

        // 6) 같은 토큰 재수락은 409 — 이미 처리된 초대
        given()
            .cookie(cookieName(), accessToken(stranger))
            .body(mapOf("token" to token))
            .post("/v1/invitations/accept-by-token")
            .then()
            .statusCode(409)
            .body("error.code", equalTo("INVITATION_NOT_PENDING"))
    }

    private fun awaitExecutorIdle() {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            val pool = emailExecutor.threadPoolExecutor
            if (pool.queue.isEmpty() && pool.activeCount == 0) return
            Thread.sleep(20)
        }
        throw AssertionError("5초 안에 발송 executor가 비지 않았습니다")
    }

    private fun awaitSentEmail(): com.heymoa.workspace.application.InvitationEmail {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            recordingSender.lastEmail?.let { return it }
            Thread.sleep(50)
        }
        throw AssertionError("5초 안에 발송 핸들러가 호출되지 않았습니다")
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
