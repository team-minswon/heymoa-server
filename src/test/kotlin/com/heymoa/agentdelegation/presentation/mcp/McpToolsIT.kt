package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.CreateAgentDelegationService
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mcp.McpTestClient
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class McpToolsIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val mcp: McpTestClient,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `개인 토큰으로 붙어 연결 정보 도구로 맡긴 워크스페이스를 읽는다`() {
        val workspace = fixtures.workspace(name = "결제 개편 팀")
        val member = fixtures.addMember(workspace)
        val token = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북").token

        val initialized = mcp.json(mcp.initialize(token))
        val tools = mcp.json(mcp.post("tools/list", token = token))
        val called = mcp.json(mcp.callTool(token, "get_connection"))

        assertThat(initialized.at("/result/serverInfo/name").asString()).isEqualTo("heymoa")
        assertThat(tools.at("/result/tools").toList().map { it["name"].asString() }).contains("get_connection")
        assertThat(tools.at("/result/tools/0/annotations/readOnlyHint").asBoolean()).isTrue()
        assertThat(called.at("/result/structuredContent/workspaceName").asString()).isEqualTo("결제 개편 팀")
        assertThat(called.at("/result/structuredContent/connectionName").asString()).isEqualTo("노트북")
        assertThat(called.at("/result/isError").asBoolean()).isFalse()
    }

    /** 웹 페이지가 사용자 몰래 보낸 요청은 토큰이 맞아도 거절된다(DNS 리바인딩 방어). 에이전트는 Origin 을 싣지 않는다. */
    @Test
    fun `브라우저 Origin 이 실린 요청은 토큰이 맞아도 거절된다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val token = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북").token

        val response = mcp.post("tools/list", token = token, origin = "https://evil.example")

        assertThat(response.status).isEqualTo(403)
    }
}
