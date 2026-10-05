package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.infra.oauth.AgentOAuthEndpoints
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import java.time.Duration
import java.time.Instant
import java.util.UUID

class CleanupUnusedAgentOAuthClientsServiceIT(
    private val cleanupUnusedAgentOAuthClientsService: CleanupUnusedAgentOAuthClientsService,
    private val clients: RegisteredClientRepository,
    private val authorizations: OAuth2AuthorizationService,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `하루 넘게 인가 기록이 없는 등록만 지우고 쓰인 등록과 새 등록은 남긴다`() {
        val unused = client(issuedAgo = Duration.ofHours(25))
        val used = client(issuedAgo = Duration.ofHours(25)).also(::authorize)
        val fresh = client(issuedAgo = Duration.ofHours(1))

        cleanupUnusedAgentOAuthClientsService()

        assertThat(clients.findByClientId(unused.clientId)).isNull()
        assertThat(clients.findByClientId(used.clientId)).isNotNull()
        assertThat(clients.findByClientId(fresh.clientId)).isNotNull()
    }

    @Test
    fun `하루가 지난 등록 시도는 지우고 창 안의 시도는 남긴다`() {
        jdbcTemplate.update(
            "insert into agent_oauth_registration_attempts (id, ip, attempted_at) values " +
                "('0OLDATTEMPT01', '203.0.113.7', now() - interval '25 hours'), " +
                "('0NEWATTEMPT01', '203.0.113.7', now() - interval '1 hour')",
        )

        cleanupUnusedAgentOAuthClientsService()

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
