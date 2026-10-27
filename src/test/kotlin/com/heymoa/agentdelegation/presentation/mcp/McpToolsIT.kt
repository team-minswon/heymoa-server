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
        val listed = tools.at("/result/tools").toList()
        assertThat(listed.map { it["name"].asString() }).contains(
            "get_connection",
            "get_meeting",
            "get_meeting_record",
            "get_meeting_summary",
            "list_meeting_agendas",
            "list_meeting_links",
            "search",
        )
        // 쓰기 도구는 할 일 둘뿐이다(APP-1461). 목록에는 늘 나오고, 허용하지 않은 연결이 부르면 실행 전에 거절한다
        val writes = listed.filterNot { it.at("/annotations/readOnlyHint").asBoolean() }
        assertThat(writes.map { it["name"].asString() }).containsExactlyInAnyOrder("create_tasks", "update_tasks")
        // 만들기는 더하기만 하고 고치기는 지금 값을 덮는다(MCP destructiveHint 정의)
        assertThat(writes.associate { it["name"].asString() to it.at("/annotations/destructiveHint").asBoolean() })
            .containsExactlyInAnyOrderEntriesOf(mapOf("create_tasks" to false, "update_tasks" to true))
        assertThat(called.at("/result/structuredContent/workspaceName").asString()).isEqualTo("결제 개편 팀")
        assertThat(called.at("/result/structuredContent/connectionName").asString()).isEqualTo("노트북")
        assertThat(called.at("/result/isError").asBoolean()).isFalse()
    }
}
