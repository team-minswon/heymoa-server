package com.heymoa.integration.application

import com.heymoa.integration.application.dto.TokenResponse
import com.heymoa.integration.application.exception.OAuthExchangeException
import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.persistence.ToolConnectionEntity
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import com.heymoa.workspace.domain.WorkspaceMemberRole
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class GetToolAccessTokenHandlerIT(
    private val handler: GetToolAccessTokenHandler,
    private val persistRefreshedToken: PersistRefreshedTokenHandler,
    private val tokenEncryptor: TokenEncryptor,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private val server get() = MockServers.oauth

    /** tool_connections는 workspaces/users FK + 멤버 권한 검증이 있으므로 워크스페이스 멤버를 먼저 저장한다. */
    private fun fixture(): Pair<String, String> = fixtures.workspace().let { workspace ->
        requireNotNull(workspace.id) to
            requireNotNull(fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN).id)
    }

    @Test
    fun `만료 시각이 여유 있으면 저장된 access token을 그대로 반환한다`() {
        val (workspaceId, userId) = fixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnectionEntity.from(
                ToolConnection.create(
                    workspaceId,
                    ToolProvider.LINEAR,
                    userId,
                    tokenEncryptor.encrypt("at-valid"),
                    tokenEncryptor.encrypt("rt"),
                    Instant.now().plusSeconds(3600),
                    "read",
                ),
            ),
        )

        assertThat(handler.invoke(workspaceId, ToolProvider.LINEAR)).isEqualTo("at-valid")
    }

    @Test
    fun `만료 임박이면 refresh grant로 새 토큰을 발급·저장한다`() {
        val (workspaceId, userId) = fixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnectionEntity.from(
                ToolConnection.create(
                    workspaceId,
                    ToolProvider.LINEAR,
                    userId,
                    tokenEncryptor.encrypt("at-old"),
                    tokenEncryptor.encrypt("rt-old"),
                    Instant.now(),
                    "read",
                ),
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

        // 응답만 보면 저장된 rt-old를 안 실어 보내도 초록이다. 도착한 form을 열어 확인한다.
        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/oauth/token")
        assertThat(recorded.body.readUtf8())
            .contains("grant_type=refresh_token")
            .contains("refresh_token=rt-old")
            .contains("client_id=test-linear-client")
            .contains("client_secret=test-linear-secret")
    }

    /**
     * 갱신 HTTP 를 **잠금 밖에서** 하므로, 우리가 나가 있는 동안 같은 워크스페이스의 다른
     * 요청이 먼저 갱신해 둘 수 있다. 그때 뒤늦게 돌아온 쪽이 자기 결과로 덮으면 **이미
     * 호출부가 들고 나간 토큰이 지워진다** — 그쪽 요청이 401 로 끝난다.
     *
     * 잠금을 잡고 **다시 읽어** 아직 만료 상태일 때만 쓴다. 이 재확인이 잠금을 쥔 채
     * 나가지 않기 위해 치르는 값이다.
     */
    @Test
    fun `나가 있는 동안 남이 먼저 갱신했으면 뒤늦은 결과로 덮지 않는다`() {
        val (workspaceId, userId) = fixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnectionEntity.from(
                ToolConnection.create(
                    workspaceId,
                    ToolProvider.LINEAR,
                    userId,
                    tokenEncryptor.encrypt("at-남이-갱신해-둔-것"),
                    tokenEncryptor.encrypt("rt"),
                    Instant.now().plusSeconds(3600),
                    "read",
                ),
            ),
        )

        val returned = persistRefreshedToken.store(
            workspaceId,
            ToolProvider.LINEAR,
            TokenResponse(accessToken = "at-뒤늦게-돌아온-것", expiresInSeconds = 3600),
        )

        assertThat(returned).isEqualTo("at-남이-갱신해-둔-것")
        val stored = requireNotNull(
            toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.LINEAR),
        )
        assertThat(tokenEncryptor.decrypt(stored.encryptedAccessToken)).isEqualTo("at-남이-갱신해-둔-것")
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
            ToolConnectionEntity.from(
                ToolConnection.create(
                    workspaceId,
                    ToolProvider.GITHUB,
                    userId,
                    tokenEncryptor.encrypt("at"),
                    null,
                    Instant.now(),
                    null,
                ),
            ),
        )

        assertThatThrownBy { handler.invoke(workspaceId, ToolProvider.GITHUB) }
            .isInstanceOf(OAuthRefreshRequiredException::class.java)
    }

    /** provider 가 refresh grant 를 거절하면(폐기된 refresh token) 재연동 말고는 답이 없다. 저장된 토큰은 건드리지 않는다. */
    @Test
    fun `provider가 갱신을 거절하면 재인증 예외를 던지고 저장된 토큰은 그대로 둔다`() {
        val (workspaceId, userId) = fixture()
        val expiresAt = Instant.now().truncatedTo(ChronoUnit.MICROS)
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnectionEntity.from(
                ToolConnection.create(
                    workspaceId,
                    ToolProvider.LINEAR,
                    userId,
                    tokenEncryptor.encrypt("at-old"),
                    tokenEncryptor.encrypt("rt-revoked"),
                    expiresAt,
                    "read",
                ),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json")
                .setBody("""{"error":"invalid_grant"}"""),
        )

        assertThatThrownBy { handler.invoke(workspaceId, ToolProvider.LINEAR) }
            .isInstanceOf(OAuthRefreshRequiredException::class.java)

        assertThat(server.takeRequest().body.readUtf8()).contains("refresh_token=rt-revoked")
        val row =
            requireNotNull(toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.LINEAR))
        assertThat(tokenEncryptor.decrypt(row.encryptedAccessToken)).isEqualTo("at-old")
        assertThat(tokenEncryptor.decrypt(requireNotNull(row.encryptedRefreshToken))).isEqualTo("rt-revoked")
        assertThat(row.accessTokenExpiresAt).isEqualTo(expiresAt)
    }

    @Test
    fun `provider가 5xx를 주면 재인증이 아니라 일시 오류로 남긴다`() {
        val (workspaceId, userId) = fixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnectionEntity.from(
                ToolConnection.create(
                    workspaceId,
                    ToolProvider.LINEAR,
                    userId,
                    tokenEncryptor.encrypt("at-old"),
                    tokenEncryptor.encrypt("rt"),
                    Instant.now(),
                    "read",
                ),
            ),
        )
        server.enqueue(MockResponse().setResponseCode(503))

        assertThatThrownBy { handler.invoke(workspaceId, ToolProvider.LINEAR) }
            .isInstanceOf(OAuthExchangeException::class.java)
        assertThat(server.takeRequest().body.readUtf8()).contains("grant_type=refresh_token")
    }
}
