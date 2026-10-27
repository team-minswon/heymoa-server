package com.heymoa.agentdelegation.infra.oauth

import com.heymoa.agentdelegation.domain.AgentOAuthScopes
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings
import org.springframework.transaction.support.TransactionTemplate
import java.security.Principal
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * SAS 의 JDBC 저장소가 PostgreSQL 표(`blob` 을 `text`, `timestamp` 를 `timestamptz` 로 바꾼 것)에서 그대로 도는지 본다.
 * 실측(2026-10-05)은 H2 였다. 인가 기록 저장소는 코드·토큰을 digest 로만 남기도록 감싼 것이다(APP-886).
 */
class AgentOAuthStorageIT(
    private val clients: RegisteredClientRepository,
    private val authorizations: OAuth2AuthorizationService,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `등록 클라이언트를 저장하고 client_id 로 다시 읽는다`() {
        val client = publicClient()

        clients.save(client)

        val found = requireNotNull(clients.findByClientId(client.clientId))
        assertThat(found.id).isEqualTo(client.id)
        assertThat(found.redirectUris).containsExactly("http://127.0.0.1/callback")
        assertThat(found.scopes).containsExactly(AgentOAuthScopes.READ)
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
            .scopes(setOf(AgentOAuthScopes.READ))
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

    /** APP-887: SAS 기본(`reuseRefreshTokens=true`)으로 저장된 등록도 읽으면 교체가 켜져 있다. 저장된 행은 그대로다. */
    @Test
    fun `등록 클라이언트를 읽으면 저장된 설정과 상관없이 refresh 교체가 켜져 있다`() {
        val client = publicClient()
        assertThat(client.tokenSettings.isReuseRefreshTokens).isTrue()

        clients.save(client)

        assertThat(requireNotNull(clients.findByClientId(client.clientId)).tokenSettings.isReuseRefreshTokens).isFalse()
        assertThat(requireNotNull(clients.findById(client.id)).tokenSettings.isReuseRefreshTokens).isFalse()
        val stored = jdbcTemplate.queryForObject(
            "select token_settings from oauth2_registered_client where id = ?",
            String::class.java,
            client.id,
        )
        assertThat(stored).contains("\"settings.token.reuse-refresh-tokens\":true")
    }

    @Test
    fun `인가 코드와 access 토큰은 digest 로만 저장되고 원문으로 찾힌다`() {
        val authorization =
            issued(publicClient().also(clients::save), code = "raw-code", accessToken = "hmo_raw-access")

        authorizations.save(authorization)

        val stored = jdbcTemplate.queryForMap(
            "select authorization_code_value, access_token_value from oauth2_authorization where id = ?",
            authorization.id,
        )
        assertThat(stored.values.map { it.toString() })
            .allSatisfy { assertThat(it).startsWith(DigestOAuth2AuthorizationStore.PREFIX) }
            .noneMatch { it.contains("raw-") }
        assertThat(authorizations.findByToken("raw-code", OAuth2TokenType(OAuth2ParameterNames.CODE))?.id)
            .isEqualTo(authorization.id)
        assertThat(authorizations.findByToken("hmo_raw-access", OAuth2TokenType.ACCESS_TOKEN)?.id)
            .isEqualTo(authorization.id)
    }

    /** DB 에서 샌 digest 를 그대로 토큰처럼 보내도 찾히지 않는다 — 찾을 때는 언제나 digest 를 다시 건다. */
    @Test
    fun `저장된 digest 값으로는 찾히지 않는다`() {
        val authorization =
            issued(publicClient().also(clients::save), code = "raw-code", accessToken = "hmo_raw-access")
        authorizations.save(authorization)
        val storedAccess = jdbcTemplate.queryForObject(
            "select access_token_value from oauth2_authorization where id = ?",
            String::class.java,
            authorization.id,
        )!!

        assertThat(authorizations.findByToken(storedAccess, OAuth2TokenType.ACCESS_TOKEN)).isNull()
    }

    /** SAS 는 코드 재사용 때 읽어 온 기록(값이 이미 digest)을 무효로 표시해 다시 저장한다. digest 가 두 번 걸리면 못 찾는다. */
    @Test
    fun `읽어 온 기록을 무효로 표시해 다시 저장해도 원문으로 찾힌다`() {
        authorizations.save(
            issued(publicClient().also(clients::save), code = "raw-code", accessToken = "hmo_raw-access"),
        )
        val loaded = requireNotNull(authorizations.findByToken("raw-code", OAuth2TokenType(OAuth2ParameterNames.CODE)))

        authorizations.save(
            OAuth2Authorization.from(loaded).invalidate(requireNotNull(loaded.accessToken).token).build(),
        )

        val reloaded = requireNotNull(authorizations.findByToken("hmo_raw-access", OAuth2TokenType.ACCESS_TOKEN))
        assertThat(requireNotNull(reloaded.accessToken).isInvalidated).isTrue()
    }

    /**
     * 동의 허락은 위임(JPA)과 인가 코드(SAS JDBC 저장소)를 한 트랜잭션에서 쓴다(APP-886 spec 열린 질문). JDBC 저장소가 JPA
     * 트랜잭션에 함께 들어야 둘 중 하나가 실패할 때 둘 다 남지 않는다.
     */
    @Test
    fun `JPA 트랜잭션이 롤백되면 같은 트랜잭션에서 저장한 인가 기록도 남지 않는다`() {
        val client = publicClient().also(clients::save)
        val authorization = issued(client, code = "raw-code", accessToken = "hmo_raw-access")
        var userId: String? = null

        assertThatThrownBy {
            transactionTemplate.executeWithoutResult {
                userId = fixtures.user().id
                authorizations.save(authorization)
                throw IllegalStateException("롤백")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(authorizations.findById(authorization.id)).isNull()
        assertThat(jdbcTemplate.queryForObject("select count(*) from users where id = ?", Int::class.java, userId))
            .isZero()
    }

    private fun issued(client: RegisteredClient, code: String, accessToken: String): OAuth2Authorization {
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val principal = UsernamePasswordAuthenticationToken.authenticated("user-0000000001", null, emptyList())
        return OAuth2Authorization.withRegisteredClient(client)
            .principalName(principal.name)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .attribute(Principal::class.java.name, principal)
            .token(OAuth2AuthorizationCode(code, now, now.plusSeconds(300)))
            .accessToken(
                OAuth2AccessToken(
                    OAuth2AccessToken.TokenType.BEARER,
                    accessToken,
                    now,
                    now.plusSeconds(3600),
                    setOf(AgentOAuthScopes.READ),
                ),
            )
            .build()
    }

    private fun publicClient(): RegisteredClient = RegisteredClient.withId(UUID.randomUUID().toString())
        .clientId(UUID.randomUUID().toString())
        .clientIdIssuedAt(Instant.now().truncatedTo(ChronoUnit.MICROS))
        .clientName("Codex")
        .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("http://127.0.0.1/callback")
        .scope(AgentOAuthScopes.READ)
        .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build())
        .build()
}
