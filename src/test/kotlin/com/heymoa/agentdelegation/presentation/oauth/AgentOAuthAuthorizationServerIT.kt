package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.agentdelegation.domain.AgentOAuthScopes
import com.heymoa.auth.application.TokenProvider
import com.heymoa.shared.infra.AuthProperties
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
        assertThat(metadata["registration_endpoint"]).isEqualTo("$API/oauth2/register")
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
            assertThat(
                metadata["scopes_supported"] as List<*>,
            ).containsExactlyInAnyOrderElementsOf(AgentOAuthScopes.ALL)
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
    fun `scope 를 빼고 인가를 요청하면 읽기·쓰기 scope 로 채워 동의 화면에 넘긴다`() {
        val client = client("http://127.0.0.1/callback")

        val response =
            get(
                "/oauth2/authorize?${authorizeQuery(client.clientId, "http://127.0.0.1:53682/callback", scope = null)}",
                USER,
            )

        val consent = UriComponentsBuilder.fromUriString(location(response)).build()
        assertThat(decode(requireNotNull(consent.queryParams.getFirst("scope"))).split(" "))
            .containsExactlyInAnyOrderElementsOf(AgentOAuthScopes.ALL)
        val stored = jdbcTemplate.queryForObject(
            "select authorized_scopes from oauth2_authorization where state = ?",
            String::class.java,
            decode(requireNotNull(consent.queryParams.getFirst("state"))),
        )
        assertThat(stored).isNull()
        assertThat(jdbcTemplate.queryForObject("select attributes from oauth2_authorization", String::class.java))
            .contains(AgentOAuthScopes.READ, AgentOAuthScopes.WRITE)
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

    /** 동의는 쿠키 체인의 동의 API 로만 받는다(APP-886) — SAS 동의 제출로는 워크스페이스 없이 코드가 나간다. */
    @Test
    fun `SAS 동의 제출과 토큰 조회·철회는 열지 않는다`() {
        val client = client("http://127.0.0.1/callback")

        val consent = post("/oauth2/authorize", "client_id=${client.clientId}&state=x&scope=mcp%3Aread", USER)
        val introspect = post("/oauth2/introspect", "token=x")
        val revoke = post("/oauth2/revoke", "token=x")

        // 인코딩한 경로도 SAS 는 같은 엔드포인트로 읽는다 — 닫는 필터가 같은 매처로 봐야 한다
        val encoded = post("/oauth2/%61uthorize", "client_id=${client.clientId}&state=x&scope=mcp%3Aread", USER)

        assertThat(consent.statusCode()).isEqualTo(403)
        assertThat(introspect.statusCode()).isEqualTo(403)
        assertThat(revoke.statusCode()).isEqualTo(403)
        assertThat(encoded.statusCode()).isEqualTo(403)
    }

    @Test
    fun `공개 등록한 클라이언트는 읽기·쓰기 scope 와 PKCE·동의 필수를 받고 그대로 인가 요청까지 간다`() {
        val response =
            register(redirectUris = listOf("http://127.0.0.1:53682/callback"), scope = AgentOAuthScopes.READ)

        assertThat(response.statusCode()).isEqualTo(201)
        val body = mapper.readValue(response.body(), Map::class.java)
        assertThat((body["scope"] as String).split(" ")).containsExactlyInAnyOrderElementsOf(AgentOAuthScopes.ALL)
        assertThat(body["token_endpoint_auth_method"]).isEqualTo("none")
        val clientId = body["client_id"] as String
        val saved = requireNotNull(clients.findByClientId(clientId))
        assertThat(saved.clientSettings.isRequireProofKey).isTrue()
        assertThat(saved.clientSettings.isRequireAuthorizationConsent).isTrue()
        val authorize = get("/oauth2/authorize?${authorizeQuery(clientId, "http://127.0.0.1:61000/callback")}", USER)
        assertThat(location(authorize)).startsWith("$WEB/oauth/consent?")
    }

    @Test
    fun `scope 없이 등록하거나 쓰기만 요청해도 읽기·쓰기 scope 를 준다`() {
        listOf(null, AgentOAuthScopes.WRITE).forEach { scope ->
            val response = register(redirectUris = listOf("http://localhost:3118/callback"), scope = scope)

            assertThat(response.statusCode()).isEqualTo(201)
            assertThat((mapper.readValue(response.body(), Map::class.java)["scope"] as String).split(" "))
                .containsExactlyInAnyOrderElementsOf(AgentOAuthScopes.ALL)
        }
    }

    @Test
    fun `허용 밖 돌아갈 주소·다른 scope·다른 grant type 은 등록을 거절한다`() {
        val rejected = listOf(
            register(listOf("https://evil.example/callback")),
            register(listOf("http://evil.example/callback")),
            register(listOf("javascript:alert(1)")),
            register(listOf("http://127.0.0.1/callback"), scope = "mcp:read openid"),
            register(listOf("http://127.0.0.1/callback"), grantTypes = listOf("client_credentials")),
            register(listOf("http://127.0.0.1/cb,https://evil.example/callback")),
            register(listOf("http://127.0.0.1/callback"), clientName = "a".repeat(201)),
            register(List(60) { "http://127.0.0.1/callback/$it" }),
            register(
                listOf("http://127.0.0.1/callback"),
                extra = mapOf("jwks_uri" to "https://claude.ai/" + "a".repeat(2100)),
            ),
            register(listOf("http://127.0.0.1/callback"), authMethod = "private_key_jwt"),
        )

        rejected.forEach { assertThat(it.statusCode()).isEqualTo(400) }
        assertThat(json(rejected[0], 400)["error"]).isEqualTo("invalid_redirect_uri")
        assertThat(json(rejected[3], 400)["error"]).isEqualTo("invalid_client_metadata")
        assertThat(jdbcTemplate.queryForObject("select count(*) from oauth2_registered_client", Long::class.java))
            .isZero()
    }

    @Test
    fun `같은 IP 에서 1시간 상한을 넘으면 429 와 다시 시도 시각을 준다`() {
        assertThat(register(listOf("http://127.0.0.1/callback")).statusCode()).isEqualTo(201)
        val ip =
            requireNotNull(
                jdbcTemplate.queryForObject("select ip from agent_oauth_registration_attempts", String::class.java),
            )
        seedAttempts(ip, count = 59)

        val limited = register(listOf("http://127.0.0.1/callback"))

        assertThat(limited.statusCode()).isEqualTo(429)
        assertThat(limited.headers().firstValue("Retry-After").orElseThrow().toLong()).isPositive()
    }

    @Test
    fun `모든 IP 를 합친 1일 상한을 넘으면 429 다 — 인코딩한 경로로 와도`() {
        seedAttempts("203.0.113.7", count = 1000)

        assertThat(register(listOf("http://127.0.0.1/callback")).statusCode()).isEqualTo(429)
        assertThat(register(listOf("http://127.0.0.1/callback"), path = "/oauth2/%72egister").statusCode())
            .isEqualTo(429)
    }

    private fun register(
        redirectUris: List<String>,
        scope: String? = AgentOAuthScopes.READ,
        grantTypes: List<String> = listOf("authorization_code", "refresh_token"),
        clientName: String = "Codex",
        authMethod: String = "none",
        extra: Map<String, Any> = emptyMap(),
        path: String = "/oauth2/register",
    ): HttpResponse<String> {
        val body = buildMap {
            put("client_name", clientName)
            put("redirect_uris", redirectUris)
            put("grant_types", grantTypes)
            put("response_types", listOf("code"))
            put("token_endpoint_auth_method", authMethod)
            scope?.let { put("scope", it) }
            putAll(extra)
        }
        return send(
            HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))),
            null,
        )
    }

    private fun seedAttempts(ip: String, count: Int) {
        jdbcTemplate.batchUpdate(
            "insert into agent_oauth_registration_attempts (id, ip, attempted_at) values (?, ?, now() - interval '1 minute')",
            (1..count).map { arrayOf<Any>(UUID.randomUUID().toString().take(13), ip) },
        )
    }

    private fun client(redirectUri: String): RegisteredClient = RegisteredClient.withId(UUID.randomUUID().toString())
        .clientId(UUID.randomUUID().toString())
        .clientName("Codex")
        .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri(redirectUri)
        .scopes { it.addAll(AgentOAuthScopes.ALL) }
        .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build())
        .build()
        .also(clients::save)

    private fun authorizeQuery(
        clientId: String,
        redirectUri: String,
        challenge: String? = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
        method: String = "S256",
        scope: String? = AgentOAuthScopes.READ,
    ): String = buildList {
        add("response_type" to "code")
        add("client_id" to clientId)
        add("redirect_uri" to redirectUri)
        scope?.let { add("scope" to it) }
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
            // 토큰 검증이 없는(또는 탈퇴한) 사용자를 거절한다(PRO-69) — 쿠키의 사람이 실제로 있어야 한다
            jdbcTemplate.update(
                "INSERT INTO users (id, name, email, created_at, updated_at) VALUES (?, '동의자', ? , now(), now()) " +
                    "ON CONFLICT (id) DO NOTHING",
                it,
                "$it@example.com",
            )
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
        const val USER = "0OAUTHUSER001"
    }
}
