package com.heymoa.integration.application

import com.heymoa.integration.application.exception.InvalidOAuthStateException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.integration.saveUserId
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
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
) : AbstractIntegrationTest() {
    @Test
    fun `콜백을 완료하면 토큰이 암호화되어 저장된다`() {
        val userId = saveUserId(workspaceJpaRepository, userJpaRepository)
        val issued = oAuthStateHandler.issue(userId, ToolProvider.LINEAR)
        server.enqueue(
            jsonResponse("""{"access_token":"plain-at","refresh_token":"plain-rt","expires_in":3600,"scope":"read"}"""),
        )

        val provider = service(issued.state, issued.nonce, "auth-code")

        assertThat(provider).isEqualTo(ToolProvider.LINEAR)
        val row = toolConnectionJpaRepository.findByUserIdAndProvider(userId, ToolProvider.LINEAR)!!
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
        val userId = saveUserId(workspaceJpaRepository, userJpaRepository)
        val issued = oAuthStateHandler.issue(userId, ToolProvider.LINEAR)

        assertThatThrownBy { service(issued.state, "wrong-nonce", "code") }
            .isInstanceOf(InvalidOAuthStateException::class.java)
    }

    @Test
    fun `재연동 시 provider가 refresh token을 안 주면 기존 값을 보존한다`() {
        val userId = saveUserId(workspaceJpaRepository, userJpaRepository)
        val first = oAuthStateHandler.issue(userId, ToolProvider.GITHUB)
        server.enqueue(
            jsonResponse("""{"access_token":"at-1","refresh_token":"rt-1","expires_in":3600,"scope":"repo"}"""),
        )
        service(first.state, first.nonce, "code-1")

        val second = oAuthStateHandler.issue(userId, ToolProvider.GITHUB)
        server.enqueue(jsonResponse("""{"access_token":"at-2","expires_in":3600}"""))
        service(second.state, second.nonce, "code-2")

        val row = toolConnectionJpaRepository.findByUserIdAndProvider(userId, ToolProvider.GITHUB)!!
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
