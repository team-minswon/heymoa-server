package com.heymoa.agentdelegation.presentation.oauth

import ch.qos.logback.classic.Level
import com.heymoa.agentdelegation.application.RevokeAgentDelegationService
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentOAuthScopes
import com.heymoa.agentdelegation.infra.oauth.DigestOAuth2AuthorizationStore
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.AgentDelegationStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.support.log.LogCapture
import com.heymoa.support.mcp.McpTestClient
import com.heymoa.support.oauth.AgentOAuthTestClient
import com.heymoa.support.oauth.AgentOAuthTestClient.Companion.AGENT_STATE
import com.heymoa.support.oauth.AgentOAuthTestClient.Companion.CALLBACK
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import tools.jackson.databind.json.JsonMapper
import java.net.http.HttpResponse

/**
 * 에이전트가 하는 그대로 실제 포트로 흐름을 잇는다(APP-886) — 인가 요청 → 동의 API 허락 → 코드 교환. 응답은 SAS 토큰
 * 엔드포인트의 것이라 MockMvc 가 아니라 소켓으로 본다.
 */
class AgentOAuthTokenFlowIT(
    private val oauth: AgentOAuthTestClient,
    private val fixtures: Fixtures,
    private val mapper: JsonMapper,
    private val mcp: McpTestClient,
    private val delegationStore: AgentDelegationStore,
    private val jdbcTemplate: JdbcTemplate,
    private val store: DigestOAuth2AuthorizationStore,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val workspaceMembers: WorkspaceMemberStore,
) : AbstractIntegrationTest() {
    @Test
    fun `받은 토큰으로 MCP 도구를 부르면 성공하고 그 위임의 사용 내역에 남는다 — 서버 세션 없이`() {
        val approved = approve()
        val exchanged = oauth.exchange(approved.client.clientId, approved.code)
        val token = json(exchanged)["access_token"] as String

        val called = mcp.callTool(token, "list_projects")

        assertThat(called.status).isEqualTo(200)
        assertThat(mcp.json(called).has("error")).isFalse()
        val delegationId = delegationStore.findAllDelegations().single { it.userId == approved.userId }.id
        val usages = jdbcTemplate.queryForObject(
            "select count(*) from agent_delegation_usages where delegation_id = ? and tool_name = 'list_projects'",
            Int::class.java,
            delegationId,
        )
        assertThat(usages).isEqualTo(1)
        assertThat(approved.setCookies + exchanged.headers().allValues("Set-Cookie"))
            .noneMatch { it.startsWith("JSESSIONID") }
    }

    @Test
    fun `인가 코드를 다시 쓰면 처음 받은 토큰도 MCP 에서 401 이다`() {
        val approved = approve()
        val token = json(oauth.exchange(approved.client.clientId, approved.code))["access_token"] as String
        assertThat(mcp.callTool(token, "list_projects").status).isEqualTo(200)

        oauth.exchange(approved.client.clientId, approved.code)

        assertThat(mcp.callTool(token, "list_projects").status).isEqualTo(401)
    }

    @Test
    fun `허락으로 받은 코드를 한 시간짜리 hmo_ access 토큰과 hmr_ refresh 토큰으로 바꾼다`() {
        val approved = approve()

        val token = json(oauth.exchange(approved.client.clientId, approved.code))

        assertThat(token["access_token"] as String).startsWith("hmo_")
        assertThat(token["token_type"]).isEqualTo("Bearer")
        assertThat((token["expires_in"] as Number).toLong()).isBetween(3_590L, 3_600L)
        assertThat(token["scope"]).isEqualTo("mcp:read")
        assertThat(token["refresh_token"] as String).startsWith("hmr_")
    }

    // ── 할 일 변경 허용(APP-1461) ─────────────────────────────────

    @Test
    fun `쓰기를 요청한 인가에 할 일 변경을 허용하면 토큰에 쓰기 범위가 실리고 위임이 허용으로 남는다`() {
        val approved = approve(scope = SCOPE_READ_WRITE, allowTaskChanges = true)

        val token = json(oauth.exchange(approved.client.clientId, approved.code))

        assertThat((token["scope"] as String).split(" ")).containsExactlyInAnyOrderElementsOf(AgentOAuthScopes.ALL)
        assertThat(delegationOf(approved).allowsTaskChanges).isTrue()
    }

    @Test
    fun `쓰기만 요청한 인가도 읽기를 더해 허락하고 할 일 변경을 허용하면 두 범위를 준다`() {
        val approved = approve(scope = AgentOAuthScopes.WRITE, allowTaskChanges = true)

        val token = json(oauth.exchange(approved.client.clientId, approved.code))

        assertThat((token["scope"] as String).split(" ")).containsExactlyInAnyOrderElementsOf(AgentOAuthScopes.ALL)
    }

    @Test
    fun `쓰기를 허락한 연결도 refresh 로 읽기만 받은 토큰은 할 일 쓰기 도구를 부르지 못한다`() {
        val approved = approve(scope = SCOPE_READ_WRITE, allowTaskChanges = true)
        val first = json(oauth.exchange(approved.client.clientId, approved.code))

        val narrowed = json(
            oauth.refresh(approved.client.clientId, first["refresh_token"] as String, scope = AgentOAuthScopes.READ),
        )
        val called = mcp.json(
            mcp.callTool(
                narrowed["access_token"] as String,
                "create_tasks",
                mapOf("items" to listOf(mapOf("projectId" to "0PROJECT00001", "content" to "좁힌 토큰으로"))),
            ),
        )

        assertThat(narrowed["scope"]).isEqualTo(AgentOAuthScopes.READ)
        assertThat(called.at("/result/isError").asBoolean()).isTrue()
        assertThat(called.at("/result/content/0/text").asString()).contains("허용하지 않았습니다")
    }

    @Test
    fun `refresh 로 쓰기만 받은 토큰은 읽기 범위가 없어 MCP 에서 401 이다`() {
        val approved = approve(scope = SCOPE_READ_WRITE, allowTaskChanges = true)
        val first = json(oauth.exchange(approved.client.clientId, approved.code))

        val narrowed = json(
            oauth.refresh(approved.client.clientId, first["refresh_token"] as String, scope = AgentOAuthScopes.WRITE),
        )

        assertThat(narrowed["scope"]).isEqualTo(AgentOAuthScopes.WRITE)
        assertThat(mcp.callTool(narrowed["access_token"] as String, "list_projects").status).isEqualTo(401)
    }

    @Test
    fun `쓰기를 요청했어도 허용하지 않으면 읽기만 허락한다`() {
        val approved = approve(scope = SCOPE_READ_WRITE)

        val token = json(oauth.exchange(approved.client.clientId, approved.code))

        assertThat(token["scope"]).isEqualTo(AgentOAuthScopes.READ)
        assertThat(delegationOf(approved).allowsTaskChanges).isFalse()
    }

    @Test
    fun `쓰기를 요청하지 않은 인가에 할 일 변경을 허용하면 400 이고 위임이 생기지 않는다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val client = oauth.client()
        val state = oauth.pendingConsent(client.clientId, userId)

        val response = postApprove(state, requireNotNull(workspace.id), userId, allowTaskChanges = true)

        assertThat(response.statusCode()).isEqualTo(400)
        assertThat(delegationStore.findAllDelegations()).noneMatch { it.userId == userId }
    }

    // ── 갱신(APP-887) ──────────────────────────────────────────────

    /**
     * 공개 클라이언트가 `client_id` 만 실어 갱신한다. 등록은 SAS 기본 토큰 설정(`reuseRefreshTokens=true`)이라, 서버가 늘
     * 교체하게 정하지 않으면 refresh 가 그대로 남는다.
     */
    @Test
    fun `refresh 로 갱신하면 access 와 refresh 가 모두 바뀌고 이전 access 는 MCP 에서 401 이다`() {
        val approved = approve()
        val first = json(oauth.exchange(approved.client.clientId, approved.code))
        val firstAccess = first["access_token"] as String
        val firstRefresh = first["refresh_token"] as String

        val second = json(oauth.refresh(approved.client.clientId, firstRefresh))

        val secondAccess = second["access_token"] as String
        val secondRefresh = second["refresh_token"] as String
        assertThat(secondAccess).startsWith("hmo_").isNotEqualTo(firstAccess)
        assertThat(secondRefresh).startsWith("hmr_").isNotEqualTo(firstRefresh)
        assertThat(mcp.callTool(firstAccess, "list_projects").status).isEqualTo(401)
        assertThat(mcp.callTool(secondAccess, "list_projects").status).isEqualTo(200)
    }

    /** 유예(10초)를 지난 것으로 만들려고 「바뀐 refresh」 행의 바뀐 시각을 당긴다. */
    @Test
    fun `바뀐 refresh 를 유예 뒤 다시 쓰면 위임이 재사용으로 회수되고 그 위임의 토큰이 모두 거절된다`() {
        val approved = approve()
        val first = json(oauth.exchange(approved.client.clientId, approved.code))
        val firstRefresh = first["refresh_token"] as String
        val second = json(oauth.refresh(approved.client.clientId, firstRefresh))
        ageRetired(firstRefresh)

        val reused = oauth.refresh(approved.client.clientId, firstRefresh)

        assertThat(json(reused, status = 400)["error"]).isEqualTo("invalid_grant")
        val delegation = delegationOf(approved)
        assertThat(delegation.revokeReason).isEqualTo(AgentDelegationRevokeReason.REFRESH_TOKEN_REUSED)
        assertThat(mcp.callTool(second["access_token"] as String, "list_projects").status).isEqualTo(401)
        assertThat(
            oauth.refresh(approved.client.clientId, second["refresh_token"] as String).statusCode(),
        ).isEqualTo(400)
    }

    /** 다른 클라이언트의 `client_id` 로 남의 바뀐 refresh 를 보내 그 연결을 끊게 할 수 없어야 한다. */
    @Test
    fun `다른 클라이언트가 남의 바뀐 refresh 를 보내면 거절만 하고 그 위임은 회수하지 않는다`() {
        val approved = approve()
        val firstRefresh = json(oauth.exchange(approved.client.clientId, approved.code))["refresh_token"] as String
        val second = json(oauth.refresh(approved.client.clientId, firstRefresh))
        ageRetired(firstRefresh)
        val other = oauth.client()

        val forged = oauth.refresh(other.clientId, firstRefresh)

        assertThat(json(forged, status = 400)["error"]).isEqualTo("invalid_grant")
        assertThat(delegationOf(approved).revokedAt).isNull()
        assertThat(mcp.callTool(second["access_token"] as String, "list_projects").status).isEqualTo(200)
    }

    @Test
    fun `갱신 요청의 resource 가 MCP 주소가 아니면 invalid_target 이고 refresh 는 바뀌지 않는다`() {
        val approved = approve()
        val refresh = json(oauth.exchange(approved.client.clientId, approved.code))["refresh_token"] as String

        val rejected = oauth.refresh(approved.client.clientId, refresh, resource = "https://evil.example/mcp")
        val accepted = oauth.refresh(approved.client.clientId, refresh)

        assertThat(json(rejected, status = 400)["error"]).isEqualTo("invalid_target")
        assertThat(json(accepted)["refresh_token"] as String).startsWith("hmr_")
    }

    @Test
    fun `바뀐 refresh 를 유예 안에 다시 쓰면 거절만 하고 위임과 새 토큰은 살아 있다`() {
        val approved = approve()
        val firstRefresh = json(oauth.exchange(approved.client.clientId, approved.code))["refresh_token"] as String
        val second = json(oauth.refresh(approved.client.clientId, firstRefresh))

        val retried = oauth.refresh(approved.client.clientId, firstRefresh)

        assertThat(json(retried, status = 400)["error"]).isEqualTo("invalid_grant")
        assertThat(delegationOf(approved).revokedAt).isNull()
        assertThat(mcp.callTool(second["access_token"] as String, "list_projects").status).isEqualTo(200)
        assertThat(
            oauth.refresh(approved.client.clientId, second["refresh_token"] as String).statusCode(),
        ).isEqualTo(200)
    }

    @Test
    fun `같은 refresh 를 동시에 두 번 보내면 하나만 새 토큰을 받고 위임은 살아 있다`() {
        val approved = approve()
        val refresh = json(oauth.exchange(approved.client.clientId, approved.code))["refresh_token"] as String

        val results = runConcurrently(
            { oauth.refresh(approved.client.clientId, refresh) },
            { oauth.refresh(approved.client.clientId, refresh) },
        ).map { it.getOrThrow() }

        assertThat(results.map { it.statusCode() }).containsExactlyInAnyOrder(200, 400)
        assertThat(delegationOf(approved).revokedAt).isNull()
    }

    @Test
    fun `회수·유휴 만료·멤버십 종료된 위임의 refresh 는 거절된다`() {
        val revoked = approve()
        val expired = approve()
        val left = approve()
        val refreshes = listOf(revoked, expired, left).associateWith {
            json(oauth.exchange(it.client.clientId, it.code))["refresh_token"] as String
        }
        revokeAgentDelegationService(revoked.userId, requireNotNull(delegationOf(revoked).id))
        jdbcTemplate.update(
            "update agent_delegations set expires_at = now() - interval '1 second' where id = ?",
            delegationOf(expired).id,
        )
        val leftDelegation = delegationOf(left)
        workspaceMembers.delete(
            requireNotNull(workspaceMembers.findByWorkspaceIdAndUserId(leftDelegation.workspaceId, left.userId)),
        )

        refreshes.forEach { (approved, refresh) ->
            val response = oauth.refresh(approved.client.clientId, refresh)
            assertThat(json(response, status = 400)["error"]).isEqualTo("invalid_grant")
        }
    }

    @Test
    fun `회수된 위임의 refresh 거절은 클라이언트와 사유를 남기고 토큰 값은 남기지 않는다`() {
        val revoked = approve()
        val refresh = json(oauth.exchange(revoked.client.clientId, revoked.code))["refresh_token"] as String
        revokeAgentDelegationService(revoked.userId, requireNotNull(delegationOf(revoked).id))

        val lines = LogCapture(AgentOAuthTokenEndpointHandler::class).use { logs ->
            oauth.refresh(revoked.client.clientId, refresh)
            logs.lines("외부 에이전트 OAuth 토큰 발급 거절", Level.INFO)
        }

        assertThat(lines).containsExactly(
            "외부 에이전트 OAuth 토큰 발급 거절: clientId=${revoked.client.clientId}, grantType=refresh_token, reason=invalid_grant",
        )
    }

    @Test
    fun `refresh 원문은 인가 기록에도 바뀐 refresh 표에도 남지 않는다`() {
        val approved = approve()
        val firstRefresh = json(oauth.exchange(approved.client.clientId, approved.code))["refresh_token"] as String
        val secondRefresh = json(oauth.refresh(approved.client.clientId, firstRefresh))["refresh_token"] as String

        val leaked = jdbcTemplate.queryForObject(
            """
                select (select count(*) from oauth2_authorization where refresh_token_value in (?, ?))
                     + (select count(*) from agent_oauth_retired_refresh_tokens where token_digest in (?, ?))
            """.trimIndent(),
            Int::class.java,
            firstRefresh,
            secondRefresh,
            firstRefresh,
            secondRefresh,
        )
        assertThat(leaked).isZero()
        val retired = jdbcTemplate.queryForObject(
            "select count(*) from agent_oauth_retired_refresh_tokens where token_digest = ?",
            Int::class.java,
            store.digestOf(firstRefresh),
        )
        assertThat(retired).isEqualTo(1)
    }

    @Test
    fun `등록되지 않은 client_id 와 기밀 클라이언트의 client_id 만 실은 갱신은 401 이다`() {
        val approved = approve()
        val refresh = json(oauth.exchange(approved.client.clientId, approved.code))["refresh_token"] as String
        val confidential = oauth.client(confidential = true)

        val unknown = oauth.refresh("no-such-client", refresh)
        val impersonated = oauth.refresh(confidential.clientId, refresh)

        assertThat(unknown.statusCode()).isEqualTo(401)
        assertThat(impersonated.statusCode()).isEqualTo(401)
    }

    @Test
    fun `client_id 없이 로그인 쿠키만 실은 갱신은 invalid_client 다`() {
        val approved = approve()

        val response = oauth.post(
            "/oauth2/token",
            "grant_type=refresh_token&refresh_token=unknown",
            userId = approved.userId,
        )

        // 클라이언트 인증 필터가 아니라 토큰 엔드포인트가 거절해 400 이다 — SAS 갱신 처리의 같은 거절과 같다
        assertThat(json(response, status = 400)["error"]).isEqualTo("invalid_client")
    }

    @Test
    fun `같은 인가 코드를 다시 쓰면 invalid_grant 다`() {
        val approved = approve()
        json(oauth.exchange(approved.client.clientId, approved.code))

        val again = oauth.exchange(approved.client.clientId, approved.code)

        assertThat(json(again, status = 400)["error"]).isEqualTo("invalid_grant")
    }

    /**
     * 같은 코드가 동시에 두 번 오면 SAS 는 둘 다 안 쓰인 코드로 읽는다. 행을 잠가 줄 세우면 하나만 토큰을 받고, 늦은 쪽이
     * 재사용으로 처리돼 앞서 나간 토큰까지 무효가 된다(코드가 새어 나간 상황이라 둘 다 믿지 않는다).
     */
    @Test
    fun `같은 인가 코드를 동시에 두 번 바꾸면 하나만 토큰을 받고 그 토큰도 무효가 된다`() {
        val approved = approve()

        val results = runConcurrently(
            { oauth.exchange(approved.client.clientId, approved.code) },
            { oauth.exchange(approved.client.clientId, approved.code) },
        ).map { it.getOrThrow() }

        assertThat(results.map { it.statusCode() }).containsExactlyInAnyOrder(200, 400)
        val token = json(results.single { it.statusCode() == 200 })["access_token"] as String
        assertThat(mcp.callTool(token, "list_projects").status).isEqualTo(401)
    }

    @Test
    fun `PKCE verifier 가 없거나 틀리면 토큰을 주지 않는다`() {
        val missing = approve()
        val wrong = approve()

        val withoutVerifier = oauth.exchange(missing.client.clientId, missing.code, verifier = null)
        val wrongVerifier = oauth.exchange(wrong.client.clientId, wrong.code, verifier = "x".repeat(43))

        // verifier 가 없으면 공개 클라이언트 요청으로 보지 않아(SAS) 클라이언트 인증 없이 체인의 401 로 끝난다
        assertThat(withoutVerifier.statusCode()).isEqualTo(401)
        assertThat(json(wrongVerifier, status = 400)["error"]).isEqualTo("invalid_grant")
    }

    @Test
    fun `인가 요청의 resource 가 MCP 주소가 아니면 돌아갈 주소로 invalid_target 을 보낸다`() {
        val userId = requireNotNull(fixtures.addMember(fixtures.workspace()).id)
        val client = oauth.client()

        val response = oauth.get(
            "/oauth2/authorize?${oauth.authorizeQuery(client.clientId, resource = "https://evil.example/mcp")}",
            userId,
        )

        assertThat(response.statusCode()).isEqualTo(302)
        val location = oauth.location(response)
        assertThat(location).startsWith("$CALLBACK?")
        assertThat(oauth.queryParam(location, "error")).isEqualTo("invalid_target")
        assertThat(oauth.queryParam(location, "state")).isEqualTo(AGENT_STATE)
    }

    @Test
    fun `토큰 요청의 resource 가 MCP 주소가 아니면 invalid_target 이고 없으면 받는다`() {
        val mismatched = approve()
        val omitted = approve(resource = null)

        val rejected = oauth.exchange(
            mismatched.client.clientId,
            mismatched.code,
            resource = "https://evil.example/mcp",
        )
        val accepted = oauth.exchange(omitted.client.clientId, omitted.code, resource = null)

        assertThat(json(rejected, status = 400)["error"]).isEqualTo("invalid_target")
        assertThat(json(accepted)["access_token"] as String).startsWith("hmo_")
    }

    private fun approve(
        resource: String? = AgentOAuthTestClient.RESOURCE,
        scope: String = AgentOAuthScopes.READ,
        allowTaskChanges: Boolean? = null,
    ): Approved {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val client = oauth.client()
        val state = oauth.pendingConsent(
            client.clientId,
            userId,
            oauth.authorizeQuery(client.clientId, resource = resource, scope = scope),
        )
        val response = postApprove(state, requireNotNull(workspace.id), userId, allowTaskChanges)
        val redirectUri = (json(response)["data"] as Map<*, *>)["redirectUri"] as String
        return Approved(
            client,
            requireNotNull(oauth.queryParam(redirectUri, "code")),
            userId,
            response.headers().allValues("Set-Cookie"),
        )
    }

    private fun postApprove(state: String, workspaceId: String, userId: String, allowTaskChanges: Boolean?) =
        oauth.postJson(
            "/v1/agent-oauth/consent/approve",
            mapper.writeValueAsString(
                mapOf("state" to state, "workspaceId" to workspaceId, "allowTaskChanges" to allowTaskChanges)
                    .filterValues { it != null },
            ),
            userId,
        )

    private fun delegationOf(approved: Approved) = delegationStore.findAllDelegations().single {
        it.userId ==
            approved.userId
    }

    private fun ageRetired(refreshToken: String) {
        jdbcTemplate.update(
            "update agent_oauth_retired_refresh_tokens set retired_at = now() - interval '1 minute' where token_digest = ?",
            store.digestOf(refreshToken),
        )
    }

    private fun json(response: HttpResponse<String>, status: Int = 200): Map<*, *> {
        assertThat(response.statusCode()).withFailMessage { response.body() }.isEqualTo(status)
        return mapper.readValue(response.body(), Map::class.java)
    }

    private companion object {
        val SCOPE_READ_WRITE = "${AgentOAuthScopes.READ} ${AgentOAuthScopes.WRITE}"
    }

    private data class Approved(
        val client: RegisteredClient,
        val code: String,
        val userId: String,
        val setCookies: List<String>,
    )
}
