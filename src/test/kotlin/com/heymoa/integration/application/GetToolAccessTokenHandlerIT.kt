package com.heymoa.integration.application

import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.integration.saveWorkspaceMember
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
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
import java.time.Instant

class GetToolAccessTokenHandlerIT(
    private val handler: GetToolAccessTokenHandler,
    private val tokenEncryptor: TokenEncryptor,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
) : AbstractIntegrationTest() {
    private fun fixture() = saveWorkspaceMember(workspaceJpaRepository, userJpaRepository, workspaceMemberJpaRepository)

    @Test
    fun `만료 시각이 여유 있으면 저장된 access token을 그대로 반환한다`() {
        val (workspaceId, userId) = fixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(
                workspaceId,
                ToolProvider.LINEAR,
                userId,
                tokenEncryptor.encrypt("at-valid"),
                tokenEncryptor.encrypt("rt"),
                Instant.now().plusSeconds(3600),
                "read",
            ),
        )

        assertThat(handler.invoke(workspaceId, ToolProvider.LINEAR)).isEqualTo("at-valid")
    }

    @Test
    fun `만료 임박이면 refresh grant로 새 토큰을 발급·저장한다`() {
        val (workspaceId, userId) = fixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(
                workspaceId,
                ToolProvider.LINEAR,
                userId,
                tokenEncryptor.encrypt("at-old"),
                tokenEncryptor.encrypt("rt-old"),
                Instant.now(),
                "read",
            ),
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"access_token":"at-new","refresh_token":"rt-new","expires_in":3600}"""),
        )

        val token = handler.invoke(workspaceId, ToolProvider.LINEAR)

        assertThat(token).isEqualTo("at-new")
        val row = toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.LINEAR)!!
        assertThat(tokenEncryptor.decrypt(row.encryptedAccessToken)).isEqualTo("at-new")
        assertThat(tokenEncryptor.decrypt(row.encryptedRefreshToken!!)).isEqualTo("rt-new")
    }

    @Test
    fun `연동이 없으면 null을 반환한다`() {
        val (workspaceId, _) = fixture()

        assertThat(handler.invoke(workspaceId, ToolProvider.GITHUB)).isNull()
    }

    @Test
    fun `refresh token 없이 만료되면 재인증 예외를 던진다`() {
        val (workspaceId, userId) = fixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(
                workspaceId,
                ToolProvider.GITHUB,
                userId,
                tokenEncryptor.encrypt("at"),
                null,
                Instant.now(),
                null,
            ),
        )

        assertThatThrownBy { handler.invoke(workspaceId, ToolProvider.GITHUB) }
            .isInstanceOf(OAuthRefreshRequiredException::class.java)
    }

    companion object {
        private val server = MockWebServer().apply { start() }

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
