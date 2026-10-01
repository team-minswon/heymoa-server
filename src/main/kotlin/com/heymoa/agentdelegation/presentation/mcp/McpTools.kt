package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.GetAgentConnectionService
import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import io.modelcontextprotocol.spec.McpSchema
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.ObjectMapper

/**
 * 외부 에이전트에 여는 도구들. 도구는 컨트롤러와 같은 자리다 — 위임을 받아 application 서비스를 부르고 결과를
 * 옮길 뿐이다. 도구가 늘면 여기 `@Bean` 을 더한다.
 */
@Configuration
class McpTools(private val objectMapper: ObjectMapper) {
    private val inputValidator = DefaultJsonSchemaValidator()

    @Bean
    fun getConnectionTool(getAgentConnectionService: GetAgentConnectionService): SyncToolSpecification = readTool(
        name = "get_connection",
        title = "연결 정보",
        description = "이 연결이 맡은 HeyMoa 워크스페이스와 연결 이름을 돌려줍니다. 다른 도구를 쓰기 전에 어디를 읽게 되는지 확인할 때 씁니다.",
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

    /**
     * 읽기 도구 하나를 만든다. 위임을 맥락에서 꺼내 넘기고, 사용 내역 상자에 도구 이름·건수·실패 여부만 적는다 —
     * 인자와 결과 본문은 적지 않는다.
     *
     * 입력 형식도 여기서 본다. SDK 의 앞단 검사는 꺼 두었다([McpServerConfig]) — 거기서 걸리면 도구에 닿지 않아
     * 형식이 틀린 호출이 「도구 없음·성공」으로 남는다.
     *
     * 읽기 전용 표시는 클라이언트용 힌트일 뿐이다. 실제로 막는 것은 인증 필터의 판정과 도구가 부르는 서비스다.
     */
    private fun readTool(
        name: String,
        title: String,
        description: String,
        inputSchema: Map<String, Any>,
        handler: (ActiveAgentDelegation, McpSchema.CallToolRequest) -> ToolOutput,
    ): SyncToolSpecification {
        val tool = McpSchema.Tool.builder()
            .name(name)
            .title(title)
            .description(description)
            .inputSchema(inputSchema)
            .annotations(
                McpSchema.ToolAnnotations.builder()
                    .title(title)
                    .readOnlyHint(true)
                    .destructiveHint(false)
                    .idempotentHint(true)
                    .openWorldHint(false)
                    .build(),
            )
            .build()
        return SyncToolSpecification(tool) { context, request ->
            val usage = context.get(McpRequestUsage.ATTRIBUTE) as McpRequestUsage
            val delegation = context.get(McpRequestUsage.ACTIVE_DELEGATION_ATTRIBUTE) as ActiveAgentDelegation
            usage.toolName = name
            val validation = inputValidator.validate(inputSchema, request.arguments() ?: emptyMap<String, Any>())
            if (!validation.valid()) {
                usage.toolFailed = true
                return@SyncToolSpecification McpSchema.CallToolResult.builder()
                    .addTextContent("입력이 도구 형식과 다릅니다: ${validation.errorMessage()}")
                    .isError(true)
                    .build()
            }
            val output = runCatching { handler(delegation, request) }.getOrElse {
                usage.toolFailed = true
                throw it
            }
            usage.resultCount = output.resultCount
            McpSchema.CallToolResult.builder()
                .structuredContent(output.structured)
                .addTextContent(objectMapper.writeValueAsString(output.structured))
                .isError(false)
                .build()
        }
    }

    private data class ToolOutput(val structured: Any, val resultCount: Int)
}
