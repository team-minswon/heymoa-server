package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.agentdelegation.infra.oauth.AgentOAuthEndpoints
import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.infra.AuthProperties
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings
import org.springframework.web.util.UriComponentsBuilder
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

/**
 * 인가 서버 체인을 실제 포트로 부른다. SAS 엔드포인트는 서블릿 필터라 리다이렉트·헤더를 그대로 봐야 한다.
 *
 * 시험 서버는 임의 포트에서 뜨고 설정의 공개 주소(`app.api.base-url`)는 `http://localhost:8080` 이다 — 메타데이터가 요청
 * 주소가 아니라 설정에서 만들어지는지가 그대로 드러난다.
 */
class AgentOAuthAuthorizationServerIT(
    private val clients: RegisteredClientRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
    private val jdbcTemplate: JdbcTemplate,
    private val environment: Environment,
    private val mapper: JsonMapper,
) : AbstractIntegrationTest() {
    private val http = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    @Test
    fun `인가 서버 메타데이터는 설정의 공개 주소와 쓰는 방식만 알린다`() {
        val metadata = json(get("/.well-known/oauth-authorization-server"))

        assertThat(metadata["issuer"]).isEqualTo(API)
        assertThat(metadata["authorization_endpoint"]).isEqualTo("$API/oauth2/authorize")
        assertThat(metadata["registration_endpoint"]).isNull()
        assertThat(metadata["code_challenge_methods_supported"]).isEqualTo(listOf("S256"))
        assertThat(metadata["grant_types_supported"]).isEqualTo(listOf("authorization_code", "refresh_token"))
        assertThat(metadata["token_endpoint_auth_methods_supported"] as List<*>).contains("none")
        assertThat(metadata.keys).doesNotContain("introspection_endpoint", "revocation_endpoint", "jwks_uri")
    }

    @Test
    fun `보호 리소스 메타데이터는 MCP 주소와 인가 서버와 scope 를 알린다`() {
        listOf("/.well-known/oauth-protected-resource/mcp", "/.well-known/oauth-protected-resource").forEach { path ->
            val metadata = json(get(path))

            assertThat(metadata["resource"]).isEqualTo("$API/mcp")
            assertThat(metadata["authorization_servers"]).isEqualTo(listOf(API))
            assertThat(metadata["scopes_supported"]).isEqualTo(listOf(AgentOAuthEndpoints.SCOPE))
            assertThat(metadata["bearer_methods_supported"]).isEqualTo(listOf("header"))
        }
    }

    @Test
    fun `로그인 쿠키 없는 인가 요청은 같은 쿼리를 들고 web 입구로 간다`() {
        val client = client("http://127.0.0.1/callback")
        val query = authorizeQuery(client.clientId, "http://127.0.0.1:53682/callback")

        val response = get("/oauth2/authorize?$query")

        assertThat(response.statusCode()).isEqualTo(302)
        assertThat(location(response)).isEqualTo("$WEB/oauth/authorize?$query")
        assertNoSession(response)
    }

    @Test
    fun `로그인한 인가 요청은 web 동의 화면으로 가고 진행 중인 인가 기록이 남는다`() {
        val client = client("http://127.0.0.1/callback")

        val response =
            get("/oauth2/authorize?${authorizeQuery(client.clientId, "http://127.0.0.1:53682/callback")}", USER)

        assertThat(response.statusCode()).isEqualTo(302)
        val consent = UriComponentsBuilder.fromUriString(location(response)).build()
        assertThat("${consent.scheme}://${consent.host}:${consent.port}${consent.path}").isEqualTo("$WEB/oauth/consent")
        assertThat(consent.queryParams.getFirst("client_id")).isEqualTo(client.clientId)
        val state = requireNotNull(consent.queryParams.getFirst("state"))
        val principal = jdbcTemplate.queryForObject(
            "select principal_name from oauth2_authorization where state = ?",
            String::class.java,
            decode(state),
        )
        assertThat(principal).isEqualTo(USER)
        assertNoSession(response)
    }

    @Test
    fun `loopback 은 포트만 다르면 받는다 — localhost 도`() {
        val ip = client("http://127.0.0.1/callback")
        val named = client("http://localhost:3118/callback")

        val byIp = get("/oauth2/authorize?${authorizeQuery(ip.clientId, "http://127.0.0.1:61111/callback")}", USER)
        val byName = get("/oauth2/authorize?${authorizeQuery(named.clientId, "http://localhost:5000/callback")}", USER)

        assertThat(location(byIp)).startsWith("$WEB/oauth/consent?")
        assertThat(location(byName)).startsWith("$WEB/oauth/consent?")
    }

    @Test
    fun `등록과 다른 주소로 돌아가려는 요청은 그 주소로 보내지 않고 거절한다`() {
        val client = client("http://127.0.0.1/callback")

        val otherPath = get("/oauth2/authorize?${authorizeQuery(client.clientId, "http://127.0.0.1:5000/other")}", USER)
        val remote = get("/oauth2/authorize?${authorizeQuery(client.clientId, "https://evil.example/callback")}", USER)

        listOf(otherPath, remote).forEach {
            assertThat(it.statusCode()).isEqualTo(400)
            assertThat(it.headers().firstValue("Location")).isEmpty
            assertThat(json(it, 400)["error"]).isEqualTo("invalid_request")
        }
    }

    @Test
    fun `PKCE 가 없거나 plain 이면 동의 화면으로 가지 않고 거절한다`() {
        val client = client("http://127.0.0.1/callback")
        val redirect = "http://127.0.0.1:53682/callback"

        val missing = get("/oauth2/authorize?${authorizeQuery(client.clientId, redirect, challenge = null)}", USER)
        val plain = get("/oauth2/authorize?${authorizeQuery(client.clientId, redirect, method = "plain")}", USER)

        listOf(missing, plain).forEach {
            assertThat(location(it)).startsWith("$redirect?error=invalid_request")
        }
    }

    @Test
    fun `동의 제출과 토큰 발급은 아직 열지 않는다`() {
        val client = client("http://127.0.0.1/callback")

        val consent = post("/oauth2/authorize", "client_id=${client.clientId}&state=x&scope=mcp%3Aread", USER)
        val token = post("/oauth2/token", "grant_type=authorization_code&client_id=${client.clientId}&code=x")

        assertThat(consent.statusCode()).isEqualTo(403)
        assertThat(token.statusCode()).isEqualTo(403)
    }

    private fun client(redirectUri: String): RegisteredClient = RegisteredClient.withId(UUID.randomUUID().toString())
        .clientId(UUID.randomUUID().toString())
        .clientName("Codex")
        .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri(redirectUri)
        .scope(AgentOAuthEndpoints.SCOPE)
        .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build())
        .build()
        .also(clients::save)

    private fun authorizeQuery(
        clientId: String,
        redirectUri: String,
        challenge: String? = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
        method: String = "S256",
    ): String = buildList {
        add("response_type" to "code")
        add("client_id" to clientId)
        add("redirect_uri" to redirectUri)
        add("scope" to AgentOAuthEndpoints.SCOPE)
        add("state" to "agent-state")
        add("resource" to "$API/mcp")
        challenge?.let {
            add("code_challenge" to it)
            add("code_challenge_method" to method)
        }
    }.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, Charsets.UTF_8)}" }

    private fun get(path: String, userId: String? = null): HttpResponse<String> =
        send(HttpRequest.newBuilder(uri(path)).GET(), userId)

    private fun post(path: String, form: String, userId: String? = null): HttpResponse<String> = send(
        HttpRequest.newBuilder(uri(path))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form)),
        userId,
    )

    private fun send(builder: HttpRequest.Builder, userId: String?): HttpResponse<String> {
        userId?.let {
            builder.header("Cookie", "${authProperties.accessToken.cookie.name}=${tokenProvider.issueAccessToken(it)}")
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun uri(path: String) = URI("http://localhost:${environment.getRequiredProperty("local.server.port")}$path")

    private fun json(response: HttpResponse<String>, status: Int = 200): Map<*, *> {
        assertThat(response.statusCode()).isEqualTo(status)
        return mapper.readValue(response.body(), Map::class.java)
    }

    private fun location(response: HttpResponse<String>): String =
        response.headers().firstValue("Location").orElseThrow()

    private fun assertNoSession(response: HttpResponse<String>) {
        assertThat(response.headers().allValues("Set-Cookie")).noneMatch { it.startsWith("JSESSIONID") }
    }

    private fun decode(value: String) = java.net.URLDecoder.decode(value, Charsets.UTF_8)

    private companion object {
        const val API = "http://localhost:8080"
        const val WEB = "http://localhost:3000"
        const val USER = "user-0000000001"
    }
}
