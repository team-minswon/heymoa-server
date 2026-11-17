package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.GetAgentConnectionService
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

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
