package com.heymoa.support.oauth

import com.heymoa.agentdelegation.application.AgentTokenCodec
import com.heymoa.agentdelegation.domain.AgentOAuthScopes
import com.heymoa.auth.application.TokenProvider
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.support.fixture.Fixtures
import org.springframework.core.env.Environment
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.Principal
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** SAS 엔드포인트는 서블릿 필터라 MockMvc 로는 리다이렉트·헤더를 볼 수 없어 실제 포트로 부릅니다. `local.server.port` 는 웹 서버가 뜬 뒤에 들어와 호출 시점에 읽습니다. */
@Component
class AgentOAuthTestClient(
    private val clients: RegisteredClientRepository,
    private val authorizations: OAuth2AuthorizationService,
    private val fixtures: Fixtures,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
    private val environment: Environment,
) {
    private val http = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    fun client(
        redirectUri: String = REGISTERED_REDIRECT,
        name: String = "Codex",
        confidential: Boolean = false,
    ): RegisteredClient = RegisteredClient.withId(UUID.randomUUID().toString())
        .clientId(UUID.randomUUID().toString())
        .clientName(name)
        .apply {
            if (confidential) {
                clientSecret("{noop}$CONFIDENTIAL_SECRET")
                clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            } else {
                clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
            }
        }
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
        .redirectUri(redirectUri)
        .scopes { it.addAll(AgentOAuthScopes.ALL) }
        .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build())
        .build()
        .also(clients::save)

    fun issuedAccessToken(
        userId: String,
        workspaceId: String,
        delegatedAt: Instant = Instant.now(),
        tokenExpiresAt: Instant = Instant.now().plus(Duration.ofHours(1)),
        invalidated: Boolean = false,
        withCredential: Boolean = true,
    ): IssuedOAuthToken {
        val client = client()
        val value = AgentTokenCodec.OAUTH_PREFIX + UUID.randomUUID()
        val token = OAuth2AccessToken(
            OAuth2AccessToken.TokenType.BEARER,
            value,
            tokenExpiresAt.minus(Duration.ofHours(1)),
            tokenExpiresAt,
            setOf(AgentOAuthScopes.READ),
        )
        val principal = UsernamePasswordAuthenticationToken.authenticated(userId, null, emptyList())
        val issued = OAuth2Authorization.withRegisteredClient(client)
            .principalName(userId)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .attribute(Principal::class.java.name, principal)
            .accessToken(token)
            .build()
        val authorization = if (invalidated) OAuth2Authorization.from(issued).invalidate(token).build() else issued
        authorizations.save(authorization)
        val delegation = if (withCredential) {
            fixtures.oauthDelegation(
                userId,
                workspaceId,
                registeredClientId = client.id,
                authorizationId = authorization.id,
                now = delegatedAt,
            )
        } else {
            null
        }
        return IssuedOAuthToken(value, delegation?.id)
    }

    fun authorizeQuery(
        clientId: String,
        redirectUri: String = CALLBACK,
        challenge: String? = CHALLENGE,
        method: String = "S256",
        scope: String? = AgentOAuthScopes.READ,
        resource: String? = RESOURCE,
        state: String = AGENT_STATE,
    ): String = buildList {
        add("response_type" to "code")
        add("client_id" to clientId)
        add("redirect_uri" to redirectUri)
        scope?.let { add("scope" to it) }
        add("state" to state)
        resource?.let { add("resource" to it) }
        challenge?.let {
            add("code_challenge" to it)
            add("code_challenge_method" to method)
        }
    }.joinToString("&") { (key, value) -> "$key=${encode(value)}" }

    fun pendingConsent(clientId: String, userId: String, query: String = authorizeQuery(clientId)): String {
        val response = get("/oauth2/authorize?$query", userId)
        check(response.statusCode() == 302) { "동의 화면으로 가지 않았다: ${response.statusCode()} ${response.body()}" }
        val consent = UriComponentsBuilder.fromUriString(location(response)).build()
        check(consent.path == "/oauth/consent") { "동의 화면이 아니다: ${location(response)}" }
        return decode(requireNotNull(consent.queryParams.getFirst("state")))
    }

    fun exchange(
        clientId: String,
        code: String,
        verifier: String? = VERIFIER,
        redirectUri: String = CALLBACK,
        resource: String? = RESOURCE,
    ): HttpResponse<String> = post(
        "/oauth2/token",
        buildList {
            add("grant_type" to "authorization_code")
            add("client_id" to clientId)
            add("code" to code)
            add("redirect_uri" to redirectUri)
            verifier?.let { add("code_verifier" to it) }
            resource?.let { add("resource" to it) }
        }.joinToString("&") { (key, value) -> "$key=${encode(value)}" },
    )

    fun refresh(
        clientId: String,
        refreshToken: String,
        resource: String? = RESOURCE,
        scope: String? = null,
    ): HttpResponse<String> = post(
        "/oauth2/token",
        buildList {
            add("grant_type" to "refresh_token")
            add("client_id" to clientId)
            add("refresh_token" to refreshToken)
            resource?.let { add("resource" to it) }
            scope?.let { add("scope" to it) }
        }.joinToString("&") { (key, value) -> "$key=${encode(value)}" },
    )

    fun get(path: String, userId: String? = null): HttpResponse<String> =
        send(HttpRequest.newBuilder(uri(path)).GET(), userId)

    fun post(path: String, form: String, userId: String? = null): HttpResponse<String> = send(
        HttpRequest.newBuilder(uri(path))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form)),
        userId,
    )

    fun postJson(path: String, json: String, userId: String? = null): HttpResponse<String> = send(
        HttpRequest.newBuilder(uri(path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json)),
        userId,
    )

    fun location(response: HttpResponse<String>): String = response.headers().firstValue("Location").orElseThrow()

    fun queryParam(uri: String, name: String): String? =
        UriComponentsBuilder.fromUriString(uri).build().queryParams.getFirst(name)?.let(::decode)

    private fun send(builder: HttpRequest.Builder, userId: String?): HttpResponse<String> {
        userId?.let {
            builder.header("Cookie", "${authProperties.accessToken.cookie.name}=${tokenProvider.issueAccessToken(it)}")
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun uri(path: String) = URI("http://localhost:${environment.getRequiredProperty("local.server.port")}$path")

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)

    private fun decode(value: String) = URLDecoder.decode(value, Charsets.UTF_8)

    companion object {
        const val API = "http://localhost:8080"
        const val WEB = "http://localhost:3000"
        const val RESOURCE = "$API/mcp"
        const val REGISTERED_REDIRECT = "http://127.0.0.1/callback"
        const val CALLBACK = "http://127.0.0.1:53682/callback"
        const val AGENT_STATE = "agent-state"
        const val CONFIDENTIAL_SECRET = "confidential-secret"

        const val VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        const val CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
    }
}

data class IssuedOAuthToken(val token: String, val delegationId: String?)
