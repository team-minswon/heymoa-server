package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.infra.oauth.AgentOAuthEndpoints
import com.heymoa.agentdelegation.infra.oauth.DigestOAuth2AuthorizationStore
import com.heymoa.agentdelegation.infra.persistence.AgentCredentialJpaRepository
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.oauth.AgentOAuthTestClient
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.security.oauth2.core.OAuth2RefreshToken
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.transaction.PlatformTransactionManager
import java.time.Duration
import java.time.Instant
import java.util.UUID

class CleanupAgentOAuthStorageServiceIT(
    private val cleanupAgentOAuthStorageService: CleanupAgentOAuthStorageService,
    private val clients: RegisteredClientRepository,
    private val authorizations: OAuth2AuthorizationService,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
    private val oauth: AgentOAuthTestClient,
    private val delegations: AgentDelegationJpaRepository,
    private val credentials: AgentCredentialJpaRepository,
    private val storage: AgentOAuthStorageRepository,
    private val store: DigestOAuth2AuthorizationStore,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `하루 넘게 인가 기록이 없는 등록만 지우고 쓰인 등록과 새 등록은 남긴다`() {
        val unused = client(issuedAgo = Duration.ofHours(25))
        val used = client(issuedAgo = Duration.ofHours(25)).also(::authorize)
        val fresh = client(issuedAgo = Duration.ofHours(1))

        cleanupAgentOAuthStorageService()

        assertThat(clients.findByClientId(unused.clientId)).isNull()
        assertThat(clients.findByClientId(used.clientId)).isNotNull()
        assertThat(clients.findByClientId(fresh.clientId)).isNotNull()
    }

    /** APP-886: 인가 기록이 정리돼도 한 번 연결이 생긴 등록은 남아야 한다 — 등록을 저장해 둔 에이전트가 막히지 않게. */
    @Test
    fun `OAuth 연결이 생긴 적 있는 등록은 인가 기록이 없어도 남는다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val connected = client(issuedAgo = Duration.ofHours(25))
        fixtures.oauthDelegation(userId, requireNotNull(workspace.id), registeredClientId = connected.id)

        cleanupAgentOAuthStorageService()

        assertThat(clients.findByClientId(connected.clientId)).isNotNull()
    }

    @Test
    fun `하루 지난 동의 전 인가 기록은 지우고 하루 안 된 것은 남긴다`() {
        val client = client(issuedAgo = Duration.ofHours(1))
        val stale = pending(client).also { age(it, Duration.ofHours(25)) }
        val recent = pending(client)

        cleanupAgentOAuthStorageService()

        assertThat(authorizations.findById(stale.id)).isNull()
        assertThat(authorizations.findById(recent.id)).isNotNull()
    }

    @Test
    fun `코드가 교환되지 않은 채 만료된 기록은 그 위임·자격과 함께 지우고 만료 전이면 남긴다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val client = client(issuedAgo = Duration.ofHours(1))
        val expired = withCode(client, codeExpiresAt = Instant.now().minusSeconds(1))
        val live = withCode(client, codeExpiresAt = Instant.now().plusSeconds(300))
        val abandoned = fixtures.oauthDelegation(
            userId,
            workspace.id!!,
            registeredClientId = client.id,
            authorizationId = expired.id,
        )
        val waiting = fixtures.oauthDelegation(
            userId,
            workspace.id!!,
            registeredClientId = client.id,
            authorizationId = live.id,
        )

        cleanupAgentOAuthStorageService()

        assertThat(authorizations.findById(expired.id)).isNull()
        assertThat(delegations.findById(requireNotNull(abandoned.id))).isEmpty()
        assertThat(credentials.findByOauthAuthorizationId(expired.id)).isNull()
        assertThat(authorizations.findById(live.id)).isNotNull()
        assertThat(delegations.findById(requireNotNull(waiting.id))).isPresent()
    }

    /**
     * 코드 교환이 기록을 잠그고 토큰을 저장하는 동안(코드는 그사이 만료) 정리가 돈다. 정리는 교환을 기다려야 하고, 토큰이
     * 저장된 기록의 자격·위임을 지우면 안 된다 — 지우면 토큰은 나갔는데 `/mcp` 에서 401 이다.
     */
    @Test
    fun `교환 중인 기록은 정리가 기다렸다가 토큰이 저장됐으면 지우지 않는다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val client = client(issuedAgo = Duration.ofHours(1))
        val expiring = withCode(client, codeExpiresAt = Instant.now().minusSeconds(1))
        val delegation =
            fixtures.oauthDelegation(
                userId,
                workspace.id!!,
                registeredClientId = client.id,
                authorizationId = expiring.id,
            )

        commitBehind(
            transactionManager,
            held = {
                val code = requireNotNull(expiring.getToken(OAuth2AuthorizationCode::class.java)).token.tokenValue
                storage.lockAuthorizationByCode(store.digestOf(code))
                val now = Instant.now()
                authorizations.save(
                    OAuth2Authorization.from(requireNotNull(authorizations.findById(expiring.id)))
                        .accessToken(
                            OAuth2AccessToken(
                                OAuth2AccessToken.TokenType.BEARER,
                                "hmo_inflight",
                                now,
                                now.plusSeconds(3600),
                            ),
                        )
                        .build(),
                )
            },
            blocked = { cleanupAgentOAuthStorageService() },
        )

        assertThat(authorizations.findById(expiring.id)).isNotNull()
        assertThat(credentials.findByOauthAuthorizationId(expiring.id)).isNotNull()
        assertThat(delegations.findById(requireNotNull(delegation.id))).isPresent()
    }

    @Test
    fun `access 토큰이 끝난 지 하루 지난 기록은 지우고 위임과 자격은 남긴다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val old = oauth.issuedAccessToken(
            userId,
            workspace.id!!,
            tokenExpiresAt = Instant.now().minus(Duration.ofHours(25)),
        )
        val recent = oauth.issuedAccessToken(
            userId,
            workspace.id!!,
            tokenExpiresAt = Instant.now().minus(Duration.ofHours(1)),
        )
        val oldAuthorizationId = authorizationIdOf(requireNotNull(old.delegationId))
        val recentAuthorizationId = authorizationIdOf(requireNotNull(recent.delegationId))

        cleanupAgentOAuthStorageService()

        assertThat(authorizations.findById(oldAuthorizationId)).isNull()
        assertThat(delegations.findById(old.delegationId!!)).isPresent()
        assertThat(credentials.findByOauthAuthorizationId(oldAuthorizationId)).isNotNull()
        assertThat(authorizations.findById(recentAuthorizationId)).isNotNull()
    }

    /** APP-887: refresh 가 살아 있으면 access 가 끝나도 연결은 이어진다 — 기록을 지우면 갱신이 끊긴다. */
    @Test
    fun `refresh 가 살아 있는 기록은 남기고 refresh 까지 끝난 지 하루 지난 기록은 지운다`() {
        val client = client(issuedAgo = Duration.ofHours(1))
        val dayAgo = Instant.now().minus(Duration.ofHours(25))
        val refreshAlive =
            withTokens(client, accessExpiresAt = dayAgo, refreshExpiresAt = Instant.now().plus(Duration.ofDays(30)))
        val refreshDone = withTokens(client, accessExpiresAt = dayAgo, refreshExpiresAt = dayAgo)

        cleanupAgentOAuthStorageService()

        assertThat(authorizations.findById(refreshAlive.id)).isNotNull()
        assertThat(authorizations.findById(refreshDone.id)).isNull()
    }

    @Test
    fun `원래 만료가 지난 바뀐 refresh 는 지우고 아직인 것은 남긴다`() {
        val now = Instant.now()
        storage.retireRefreshToken(
            RetiredRefreshToken("sha256:expired", "authorization-1", now.minusSeconds(120), now.minusSeconds(60)),
        )
        storage.retireRefreshToken(
            RetiredRefreshToken("sha256:live", "authorization-1", now.minusSeconds(120), now.plusSeconds(3600)),
        )

        cleanupAgentOAuthStorageService()

        assertThat(storage.findRetiredRefreshToken("sha256:expired")).isNull()
        assertThat(storage.findRetiredRefreshToken("sha256:live")).isNotNull()
    }

    @Test
    fun `하루가 지난 등록 시도는 지우고 창 안의 시도는 남긴다`() {
        jdbcTemplate.update(
            "insert into agent_oauth_registration_attempts (id, ip, attempted_at) values " +
                "('0OLDATTEMPT01', '203.0.113.7', now() - interval '25 hours'), " +
                "('0NEWATTEMPT01', '203.0.113.7', now() - interval '1 hour')",
        )

        cleanupAgentOAuthStorageService()

        assertThat(jdbcTemplate.queryForList("select id from agent_oauth_registration_attempts", String::class.java))
            .containsExactly("0NEWATTEMPT01")
    }

    private fun client(issuedAgo: Duration): RegisteredClient = RegisteredClient.withId(UUID.randomUUID().toString())
        .clientId(UUID.randomUUID().toString())
        .clientIdIssuedAt(Instant.now().minus(issuedAgo))
        .clientName("claude.ai")
        .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("https://claude.ai/api/mcp/auth_callback")
        .scope(AgentOAuthEndpoints.SCOPE)
        .build()
        .also(clients::save)

    private fun pending(client: RegisteredClient): OAuth2Authorization =
        OAuth2Authorization.withRegisteredClient(client)
            .principalName("user-0000000001")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .attribute("state", "s-${UUID.randomUUID()}")
            .build()
            .also(authorizations::save)

    private fun withCode(client: RegisteredClient, codeExpiresAt: Instant): OAuth2Authorization =
        OAuth2Authorization.withRegisteredClient(client)
            .principalName("user-0000000001")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .token(OAuth2AuthorizationCode("code-${UUID.randomUUID()}", codeExpiresAt.minusSeconds(300), codeExpiresAt))
            .build()
            .also(authorizations::save)

    private fun withTokens(
        client: RegisteredClient,
        accessExpiresAt: Instant,
        refreshExpiresAt: Instant,
    ): OAuth2Authorization = OAuth2Authorization.withRegisteredClient(client)
        .principalName("user-0000000001")
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .accessToken(
            OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                "hmo_${UUID.randomUUID()}",
                accessExpiresAt.minusSeconds(3600),
                accessExpiresAt,
            ),
        )
        .refreshToken(
            OAuth2RefreshToken(
                "hmr_${UUID.randomUUID()}",
                refreshExpiresAt.minus(Duration.ofDays(90)),
                refreshExpiresAt,
            ),
        )
        .build()
        .also(authorizations::save)

    /** SAS 의 insert 는 만든 시각을 모른다(기본값 now). 오래된 기록을 만들려고 직접 당긴다. */
    private fun age(authorization: OAuth2Authorization, by: Duration) {
        jdbcTemplate.update(
            "update oauth2_authorization set created_at = now() - (? * interval '1 second') where id = ?",
            by.seconds,
            authorization.id,
        )
    }

    private fun authorizationIdOf(delegationId: String): String =
        requireNotNull(credentials.findAll().single { it.delegationId == delegationId }.oauthAuthorizationId)

    private fun authorize(client: RegisteredClient) {
        authorizations.save(
            OAuth2Authorization.withRegisteredClient(client)
                .principalName("user-0000000001")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .attribute("state", "s-${client.clientId}")
                .build(),
        )
    }
}
