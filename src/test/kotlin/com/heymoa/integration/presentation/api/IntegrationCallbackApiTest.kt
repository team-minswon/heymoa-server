package com.heymoa.integration.presentation.api

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.infra.persistence.DesktopAuthFlowJpaRepository
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.integration.application.OAuthStateHandler
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.IntegrationProperties
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.RestAssured.given
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import java.util.concurrent.TimeUnit

class IntegrationCallbackApiTest(
    private val fixtures: Fixtures,
    private val states: OAuthStateHandler,
    private val flows: DesktopAuthHandler,
    private val flowRows: DesktopAuthFlowJpaRepository,
    private val connections: ToolConnectionJpaRepository,
    private val properties: IntegrationProperties,
) : AbstractApiTest() {
    @Test
    fun `깨진 웹 access 쿠키가 있어도 웹과 Desktop의 signed callback이 각각 연결을 저장합니다`() {
        for (provider in ToolProvider.entries) {
            for (desktop in listOf(false, true)) {
                val workspace = fixtures.workspace()
                val user = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
                val workspaceId = requireNotNull(workspace.id)
                val userId = requireNotNull(user.id)
                val issued = if (desktop) {
                    states.issueDesktop(
                        workspaceId,
                        userId,
                        provider,
                    )
                } else {
                    states.issue(workspaceId, userId, provider)
                }
                val nativeState = "n".repeat(43)
                if (desktop) {
                    val ticket = flows.start(nativeState, null, userId, workspaceId, provider)
                    flows.launch(ticket)
                    flows.authenticate(ticket, userId)
                    flows.awaitProvider(ticket, issued.state)
                }
                MockServers.oauth.enqueue(
                    MockResponse().setHeader("Content-Type", "application/json")
                        .setBody("""{"access_token":"provider-token","expires_in":3600}"""),
                )

                val response = given().redirects().follow(false)
                    .cookie(cookieName(), "x.y.z")
                    .cookie(
                        "${if (desktop) DesktopBrowserAuthHandler.PROVIDER_NONCE_COOKIE_PREFIX else "integration_oauth_nonce_"}$provider",
                        issued.nonce,
                    )
                    .queryParam("state", issued.state).queryParam("code", "callback-code")
                    .get("/v1/integrations/$provider/callback").then().statusCode(302).extract().response()

                val expected = if (desktop) {
                    "app.heymoa:/integrations/callback?state=$nativeState&provider=$provider&status=success"
                } else {
                    "${properties.webRedirectUri}?provider=$provider&status=connected"
                }
                assertThat(response.header(HttpHeaders.LOCATION)).isEqualTo(expected)
                assertThat(
                    connections.findByWorkspaceIdAndProvider(workspaceId, provider)?.connectedByUserId,
                ).isEqualTo(userId)
                val request = requireNotNull(MockServers.oauth.takeRequest(5, TimeUnit.SECONDS))
                assertThat(request.method).isEqualTo("POST")
                assertThat(request.path).isEqualTo("/oauth/token")
                assertThat(request.body.readUtf8()).contains("code=callback-code")
            }
        }
    }

    @Test
    fun `access를 무시해도 불일치 nonce와 위조 state는 Desktop flow와 연결을 변경하지 않습니다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN).id)
        val workspaceId = requireNotNull(workspace.id)
        val provider = ToolProvider.LINEAR
        val issued = states.issueDesktop(workspaceId, userId, provider)
        val ticket = flows.start("n".repeat(43), null, userId, workspaceId, provider)
        flows.launch(ticket)
        flows.authenticate(ticket, userId)
        flows.awaitProvider(ticket, issued.state)
        val requestsBefore = MockServers.oauth.requestCount
        for (state in listOf(issued.state, "forged-state")) {
            given().redirects().follow(false).cookie(cookieName(), "x.y.z")
                .cookie("${DesktopBrowserAuthHandler.PROVIDER_NONCE_COOKIE_PREFIX}$provider", "wrong-nonce")
                .queryParam("state", state).queryParam("code", "callback-code")
                .get("/v1/integrations/$provider/callback").then().statusCode(302)
        }
        assertThat(connections.count()).isZero()
        assertThat(MockServers.oauth.requestCount).isEqualTo(requestsBefore)
        assertThat(flowRows.findAll().single().phase).isEqualTo("PROVIDER_PENDING")
    }

    @Test
    fun `다른 메서드와 알 수 없는 provider 및 제품과 MCP는 쿠키 우회로 인증되지 않습니다`() {
        given().cookie(cookieName(), "x.y.z").post("/v1/integrations/LINEAR/callback").then().statusCode(401)
        given().cookie(cookieName(), "x.y.z").head("/v1/integrations/LINEAR/callback").then().statusCode(401)
        given().cookie(cookieName(), "x.y.z").get("/v1/integrations/UNKNOWN/callback").then().statusCode(401)
        given().cookie(cookieName(), "x.y.z").get("/v1/users/me").then().statusCode(401)
        given().cookie(
            cookieName(),
            accessToken(fixtures.user()),
        ).body("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
            .post("/mcp").then().statusCode(401)
    }
}
