package com.heymoa.integration.application

import com.heymoa.integration.application.exception.InvalidOAuthStateException
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class CompleteToolConnectionServiceIT(
    private val service: CompleteToolConnectionService,
    private val oAuthStateHandler: OAuthStateHandler,
    private val tokenEncryptor: TokenEncryptor,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private val server get() = MockServers.oauth

    private fun fixture(role: WorkspaceMemberRole = WorkspaceMemberRole.ADMIN): Pair<Workspace, String> =
        fixtures.workspace().let { workspace ->
            workspace to requireNotNull(fixtures.addMember(workspace, role = role).id)
        }

    private fun assertTokenRequest(provider: ToolProvider, code: String) {
        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/oauth/token")
        assertThat(recorded.getHeader("Content-Type")).contains("application/x-www-form-urlencoded")
        val name = provider.name.lowercase()
        assertThat(URLDecoder.decode(recorded.body.readUtf8(), StandardCharsets.UTF_8))
            .contains("grant_type=authorization_code")
            .contains("code=$code")
            .contains("client_id=test-$name-client")
            .contains("client_secret=test-$name-secret")
            .contains("redirect_uri=http://localhost:8080/v1/integrations/${provider.name}/callback")
    }

    @Test
    fun `콜백을 완료하면 토큰이 암호화되어 저장된다`() {
        val (workspace, userId) = fixture()
        val workspaceId = requireNotNull(workspace.id)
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
        assertTokenRequest(ToolProvider.LINEAR, "auth-code")
    }

    @Test
    fun `서명이 잘못된 state는 거부한다`() {
        assertThatThrownBy { service("garbage-state", "nonce", "code") }
            .isInstanceOf(InvalidOAuthStateException::class.java)
    }

    @Test
    fun `nonce가 일치하지 않으면 거부한다`() {
        val (workspace, userId) = fixture()
        val workspaceId = requireNotNull(workspace.id)
        val issued = oAuthStateHandler.issue(workspaceId, userId, ToolProvider.LINEAR)

        assertThatThrownBy { service(issued.state, "wrong-nonce", "code") }
            .isInstanceOf(InvalidOAuthStateException::class.java)
    }

    @Test
    fun `다른 ADMIN이 재연동하면 connectedBy가 갱신된다`() {
        val (workspace, firstAdminId) = fixture()
        val workspaceId = requireNotNull(workspace.id)
        val first = oAuthStateHandler.issue(workspaceId, firstAdminId, ToolProvider.LINEAR)
        server.enqueue(jsonResponse("""{"access_token":"at-1","expires_in":3600}"""))
        service(first.state, first.nonce, "code-1")
        assertTokenRequest(ToolProvider.LINEAR, "code-1")

        val secondAdminId =
            requireNotNull(fixtures.addMember(workspace, "두번째관리자", WorkspaceMemberRole.ADMIN).id)
        val second = oAuthStateHandler.issue(workspaceId, secondAdminId, ToolProvider.LINEAR)
        server.enqueue(jsonResponse("""{"access_token":"at-2","expires_in":3600}"""))
        service(second.state, second.nonce, "code-2")
        assertTokenRequest(ToolProvider.LINEAR, "code-2")

        val row = toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.LINEAR)!!
        assertThat(row.connectedByUserId).isEqualTo(secondAdminId)
    }

    @Test
    fun `콜백 시점에 ADMIN이 아니면 거부한다`() {
        val (workspace, userId) = fixture(role = WorkspaceMemberRole.MEMBER)
        val workspaceId = requireNotNull(workspace.id)
        val issued = oAuthStateHandler.issue(workspaceId, userId, ToolProvider.LINEAR)

        assertThatThrownBy { service(issued.state, issued.nonce, "code") }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `재연동 시 provider가 refresh token을 안 주면 기존 값을 보존한다`() {
        val (workspace, userId) = fixture()
        val workspaceId = requireNotNull(workspace.id)
        val first = oAuthStateHandler.issue(workspaceId, userId, ToolProvider.GITHUB)
        server.enqueue(
            jsonResponse("""{"access_token":"at-1","refresh_token":"rt-1","expires_in":3600,"scope":"repo"}"""),
        )
        service(first.state, first.nonce, "code-1")
        assertTokenRequest(ToolProvider.GITHUB, "code-1")

        val second = oAuthStateHandler.issue(workspaceId, userId, ToolProvider.GITHUB)
        server.enqueue(jsonResponse("""{"access_token":"at-2","expires_in":3600}"""))
        service(second.state, second.nonce, "code-2")
        assertTokenRequest(ToolProvider.GITHUB, "code-2")

        val row = toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.GITHUB)!!
        assertThat(tokenEncryptor.decrypt(row.encryptedAccessToken)).isEqualTo("at-2")
        assertThat(tokenEncryptor.decrypt(row.encryptedRefreshToken!!)).isEqualTo("rt-1")
        assertThat(row.scope).isEqualTo("repo")
    }

    companion object {
        private fun jsonResponse(body: String): MockResponse =
            MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    }
}
