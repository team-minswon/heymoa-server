package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeTraversalInvalidException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.BaseException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import io.modelcontextprotocol.spec.McpSchema
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

data class ToolOutput(val structured: Any, val resultCount: Int, val refusal: String? = null) {
    companion object {
        fun refused(message: String) = ToolOutput(emptyMap<String, Any>(), 0, message)
    }
}

@Component
class McpToolFactory(private val objectMapper: ObjectMapper) {
    private val inputValidator = DefaultJsonSchemaValidator()

    fun readTool(
        name: String,
        title: String,
        description: String,
        inputSchema: Map<String, Any>,
        handler: (ActiveAgentDelegation, Map<String, Any>) -> ToolOutput,
    ): SyncToolSpecification =
        tool(name, title, description, inputSchema, readOnly = true, destructive = false, handler)

    fun writeTool(
        name: String,
        title: String,
        description: String,
        inputSchema: Map<String, Any>,
        destructive: Boolean,
        handler: (ActiveAgentDelegation, Map<String, Any>) -> ToolOutput,
    ): SyncToolSpecification = tool(name, title, description, inputSchema, readOnly = false, destructive) {
            delegation,
            arguments,
        ->
        if (delegation.allowsTaskChanges) handler(delegation, arguments) else ToolOutput.refused(WRITE_NOT_ALLOWED)
    }

    private fun tool(
        name: String,
        title: String,
        description: String,
        inputSchema: Map<String, Any>,
        readOnly: Boolean,
        destructive: Boolean,
        handler: (ActiveAgentDelegation, Map<String, Any>) -> ToolOutput,
    ): SyncToolSpecification {
        val tool = McpSchema.Tool.builder()
            .name(name)
            .title(title)
            .description(description)
            .inputSchema(inputSchema)
            .annotations(
                McpSchema.ToolAnnotations.builder()
                    .title(title)
                    .readOnlyHint(readOnly)
                    .destructiveHint(destructive)
                    .idempotentHint(readOnly)
                    .openWorldHint(false)
                    .build(),
            )
            .build()
        return SyncToolSpecification(tool) { context, request ->
            val usage = context.get(McpRequestUsage.ATTRIBUTE) as McpRequestUsage
            val delegation = context.get(McpRequestUsage.ACTIVE_DELEGATION_ATTRIBUTE) as ActiveAgentDelegation
            usage.toolName = name
            val arguments = request.arguments() ?: emptyMap()
            val validation = inputValidator.validate(inputSchema, arguments)
            if (!validation.valid()) {
                usage.toolFailed = true
                return@SyncToolSpecification failure("입력이 도구 형식과 다릅니다: ${validation.errorMessage()}")
            }
            val output = try {
                handler(delegation, arguments)
            } catch (e: BaseException) {
                usage.toolFailed = true
                return@SyncToolSpecification failure(rejection(e) ?: throw e)
            } catch (e: RuntimeException) {
                usage.toolFailed = true
                throw e
            }
            if (output.refusal != null) {
                usage.toolFailed = true
                return@SyncToolSpecification failure(output.refusal)
            }
            usage.resultCount = output.resultCount
            McpSchema.CallToolResult.builder()
                .structuredContent(output.structured)
                .addTextContent(objectMapper.writeValueAsString(output.structured))
                .isError(false)
                .build()
        }
    }

    private fun failure(message: String) = McpSchema.CallToolResult.builder()
        .addTextContent(message)
        .isError(true)
        .build()

    private fun rejection(e: BaseException): String? = when (e) {
        is ProjectNotFoundException,
        is ProjectKnowledgeItemNotFoundException,
        is NoteNotFoundException,
        is WorkspaceNotFoundException,
        ->
            "찾을 수 없습니다. 목록 도구로 다시 고르세요."

        is ProjectKnowledgePageInvalidException ->
            "이어 읽기 커서가 이 조회와 맞지 않습니다. 커서 없이 처음부터 다시 읽으세요."

        is ProjectKnowledgeConflictException ->
            "그사이 프로젝트 기억이 바뀌었습니다. 커서와 승인 판 없이 처음부터 다시 읽으세요."

        is ProjectKnowledgeTraversalInvalidException ->
            "관계 따라가기 상한을 넘었습니다. 홉 수·시작 항목 수·결과 수를 줄이세요."

        else -> null
    }

    private companion object {
        const val WRITE_NOT_ALLOWED = "이 연결은 할 일 변경을 허용하지 않았습니다. HeyMoa 에서 새로 연결하며 허용하세요."
    }
}
