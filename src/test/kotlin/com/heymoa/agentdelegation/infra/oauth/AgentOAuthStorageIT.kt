package com.heymoa.agentdelegation.infra.oauth

import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings
import java.security.Principal
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * SAS 의 JDBC 저장소가 PostgreSQL 표(`blob` 을 `text`, `timestamp` 를 `timestamptz` 로 바꾼 것)에서 그대로 도는지 본다.
 * 실측(2026-10-05)은 H2 였다.
 */
class AgentOAuthStorageIT(
    private val clients: RegisteredClientRepository,
    private val authorizations: OAuth2AuthorizationService,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `등록 클라이언트를 저장하고 client_id 로 다시 읽는다`() {
        val client = publicClient()

        clients.save(client)

        val found = requireNotNull(clients.findByClientId(client.clientId))
        assertThat(found.id).isEqualTo(client.id)
        assertThat(found.redirectUris).containsExactly("http://127.0.0.1/callback")
        assertThat(found.scopes).containsExactly(AgentOAuthEndpoints.SCOPE)
        assertThat(found.clientAuthenticationMethods).containsExactly(ClientAuthenticationMethod.NONE)
        assertThat(found.clientSettings.isRequireProofKey).isTrue()
        assertThat(found.clientIdIssuedAt).isEqualTo(client.clientIdIssuedAt)
    }

    /**
     * 진행 중인 인가 요청은 state 로 다시 찾힌다. 새로 만든 저장소 인스턴스가 읽는 것으로 「다른 ECS 태스크가 이어받는다」를
     * 대신한다 — 기억이 메모리가 아니라 DB 에 있다는 뜻이다. 주체는 표준 `UsernamePasswordAuthenticationToken` 이라야
     * Jackson 3 허용 목록을 지나 다시 읽힌다.
     */
    @Test
    fun `진행 중인 인가 요청을 저장하면 다른 저장소 인스턴스가 state 로 찾는다`() {
        val client = publicClient().also(clients::save)
        val principal = UsernamePasswordAuthenticationToken.authenticated("user-0000000001", null, emptyList())
        val request = OAuth2AuthorizationRequest.authorizationCode()
            .authorizationUri("http://localhost:8080/oauth2/authorize")
            .clientId(client.clientId)
            .redirectUri("http://127.0.0.1:53682/callback")
            .scopes(setOf(AgentOAuthEndpoints.SCOPE))
            .state("agent-state")
            .additionalParameters(mapOf("code_challenge" to "c", "code_challenge_method" to "S256"))
            .build()
        val authorization = OAuth2Authorization.withRegisteredClient(client)
            .principalName(principal.name)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .attribute(Principal::class.java.name, principal)
            .attribute(OAuth2AuthorizationRequest::class.java.name, request)
            .attribute(OAuth2ParameterNames.STATE, "consent-state")
            .build()

        authorizations.save(authorization)
        val other = JdbcOAuth2AuthorizationService(jdbcTemplate, clients)

        val found = requireNotNull(other.findByToken("consent-state", OAuth2TokenType(OAuth2ParameterNames.STATE)))
        assertThat(found.id).isEqualTo(authorization.id)
        assertThat(found.principalName).isEqualTo("user-0000000001")
        assertThat(found.getAttribute<Any>(Principal::class.java.name))
            .isInstanceOf(UsernamePasswordAuthenticationToken::class.java)
        val restored =
            requireNotNull(found.getAttribute<OAuth2AuthorizationRequest>(OAuth2AuthorizationRequest::class.java.name))
        assertThat(restored.redirectUri).isEqualTo("http://127.0.0.1:53682/callback")
        assertThat(restored.additionalParameters).containsEntry("code_challenge_method", "S256")
    }

    private fun publicClient(): RegisteredClient = RegisteredClient.withId(UUID.randomUUID().toString())
        .clientId(UUID.randomUUID().toString())
        .clientIdIssuedAt(Instant.now().truncatedTo(ChronoUnit.MICROS))
        .clientName("Codex")
        .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("http://127.0.0.1/callback")
        .scope(AgentOAuthEndpoints.SCOPE)
        .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build())
        .build()
}
