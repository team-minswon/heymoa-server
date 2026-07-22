package com.heymoa.integration.application

import com.heymoa.integration.application.exception.InvalidOAuthStateException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.integration.saveWorkspaceMember
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

class CompleteToolConnectionServiceIT(
    private val service: CompleteToolConnectionService,
    private val oAuthStateHandler: OAuthStateHandler,
    private val tokenEncryptor: TokenEncryptor,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
) : AbstractIntegrationTest() {
    private fun fixture(role: WorkspaceMemberRole = WorkspaceMemberRole.ADMIN) =
        saveWorkspaceMember(workspaceJpaRepository, userJpaRepository, workspaceMemberJpaRepository, role)

    @Test
    fun `콜백을 완료하면 토큰이 암호화되어 저장된다`() {
        val (workspaceId, userId) = fixture()
        val issued = oAuthStateHandler.issue(workspaceId, userId, ToolProvider.LINEAR)
        server.enqueue(
            jsonResponse("""{"access_token":"plain-at","refresh_token":"plain-rt","expires_in":3600,"scope":"read"}"""),
        )

        val provider = service(issued.state, issued.nonce, "auth-code")

        assertThat(provider).isEqualTo(ToolProvider.LINEAR)
        val row = toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.LINEAR)!!
        assertThat(row.connectedByUserId).isEqualTo(userId)
        assertThat(row.encryptedAccessToken).doesNotContain("plain-at")
        assertThat(tokenEncryptor.decrypt(row.encryptedAccessToken)).isEqualTo("plain-at")
        assertThat(tokenEncryptor.decrypt(row.encryptedRefreshToken!!)).isEqualTo("plain-rt")
        assertThat(row.scope).isEqualTo("read")
    }

    @Test
    fun `서명이 잘못된 state는 거부한다`() {
        assertThatThrownBy { service("garbage-state", "nonce", "code") }
            .isInstanceOf(InvalidOAuthStateException::class.java)
    }

    @Test
    fun `nonce가 일치하지 않으면 거부한다`() {
        val (workspaceId, userId) = fixture()
        val issued = oAuthStateHandler.issue(workspaceId, userId, ToolProvider.LINEAR)

        assertThatThrownBy { service(issued.state, "wrong-nonce", "code") }
            .isInstanceOf(InvalidOAuthStateException::class.java)
    }

    @Test
    fun `다른 ADMIN이 재연동하면 connectedBy가 갱신된다`() {
        val (workspaceId, firstAdminId) = fixture()
        val first = oAuthStateHandler.issue(workspaceId, firstAdminId, ToolProvider.LINEAR)
        server.enqueue(jsonResponse("""{"access_token":"at-1","expires_in":3600}"""))
        service(first.state, first.nonce, "code-1")

        val secondAdmin = userJpaRepository.saveAndFlush(
            com.heymoa.user.domain.User("두번째관리자", "${java.util.UUID.randomUUID()}@example.com", null, workspaceId),
        )
        val secondAdminId = requireNotNull(secondAdmin.id)
        workspaceMemberJpaRepository.saveAndFlush(
            com.heymoa.workspace.domain.WorkspaceMember(workspaceId, secondAdminId, WorkspaceMemberRole.ADMIN),
        )
        val second = oAuthStateHandler.issue(workspaceId, secondAdminId, ToolProvider.LINEAR)
        server.enqueue(jsonResponse("""{"access_token":"at-2","expires_in":3600}"""))
        service(second.state, second.nonce, "code-2")

        val row = toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.LINEAR)!!
        assertThat(row.connectedByUserId).isEqualTo(secondAdminId)
    }

    @Test
    fun `콜백 시점에 ADMIN이 아니면 거부한다`() {
        val (workspaceId, userId) = fixture(role = WorkspaceMemberRole.MEMBER)
        val issued = oAuthStateHandler.issue(workspaceId, userId, ToolProvider.LINEAR)

        assertThatThrownBy { service(issued.state, issued.nonce, "code") }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `재연동 시 provider가 refresh token을 안 주면 기존 값을 보존한다`() {
        val (workspaceId, userId) = fixture()
        val first = oAuthStateHandler.issue(workspaceId, userId, ToolProvider.GITHUB)
        server.enqueue(
            jsonResponse("""{"access_token":"at-1","refresh_token":"rt-1","expires_in":3600,"scope":"repo"}"""),
        )
        service(first.state, first.nonce, "code-1")

        val second = oAuthStateHandler.issue(workspaceId, userId, ToolProvider.GITHUB)
        server.enqueue(jsonResponse("""{"access_token":"at-2","expires_in":3600}"""))
        service(second.state, second.nonce, "code-2")

        val row = toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.GITHUB)!!
        assertThat(tokenEncryptor.decrypt(row.encryptedAccessToken)).isEqualTo("at-2")
        // provider가 재발급하지 않은 refresh token / scope는 기존 값을 보존한다.
        assertThat(tokenEncryptor.decrypt(row.encryptedRefreshToken!!)).isEqualTo("rt-1")
        assertThat(row.scope).isEqualTo("repo")
    }

    companion object {
        private val server = MockWebServer().apply { start() }

        private fun jsonResponse(body: String): MockResponse =
            MockResponse().setHeader("Content-Type", "application/json").setBody(body)

        @JvmStatic
        @DynamicPropertySource
        fun tokenEndpoint(registry: DynamicPropertyRegistry) {
            val url = server.url("/oauth/token").toString()
            registry.add("integration.providers.linear.token-uri") { url }
            registry.add("integration.providers.github.token-uri") { url }
        }

        @JvmStatic
        @AfterAll
        fun shutdown() {
            server.shutdown()
        }
    }
}
