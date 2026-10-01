package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.GetAgentConnectionService
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 외부 에이전트에 여는 도구들. 도구는 컨트롤러와 같은 자리다 — 위임을 받아 application 서비스를 부르고 결과를
 * 옮길 뿐이다. 프로젝트 기억을 읽는 도구는 [ProjectKnowledgeTools] 에 있다.
 */
@Configuration
class McpTools(private val tools: McpToolFactory) {
    @Bean
    fun getConnectionTool(getAgentConnectionService: GetAgentConnectionService): SyncToolSpecification = tools.readTool(
        name = "get_connection",
        title = "연결 정보",
        description = "이 연결이 맡은 HeyMoa 워크스페이스와 연결 이름을 돌려줍니다. " +
            "다른 도구를 쓰기 전에 어디를 읽게 되는지 확인할 때 씁니다.",
        inputSchema = mapOf(
            "type" to "object",
            "properties" to emptyMap<String, Any>(),
            "additionalProperties" to false,
        ),
    ) { delegation, _ ->
        val connection = getAgentConnectionService(delegation)
        ToolOutput(
            structured = mapOf(
                "connectionName" to connection.connectionName,
                "workspaceId" to connection.workspaceId,
                "workspaceName" to connection.workspaceName,
            ),
            resultCount = 1,
        )
    }
}
