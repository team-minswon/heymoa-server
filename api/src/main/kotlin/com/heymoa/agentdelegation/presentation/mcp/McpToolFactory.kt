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

/**
 * 도구 하나의 결과. [structured] 가 그대로 응답이 되고, 사용 내역에는 [resultCount] 만 남는다.
 * [refusal] 이 있으면 그 문구로 도구 오류를 낸다 — 대상은 있지만 지금 할 수 없는 것을 「했다」고 답하지 않게.
 */
data class ToolOutput(val structured: Any, val resultCount: Int, val refusal: String? = null) {
    companion object {
        fun refused(message: String) = ToolOutput(emptyMap<String, Any>(), 0, message)
    }
}

/**
 * 읽기·쓰기 도구를 만든다. 위임을 맥락에서 꺼내 넘기고, 사용 내역 상자에 도구 이름·건수·실패 여부만 적는다 —
 * 인자와 결과 본문은 적지 않는다.
 *
 * 입력 형식도 여기서 본다. SDK 의 앞단 검사는 꺼 두었다([McpServerConfig]) — 거기서 걸리면 도구에 닿지 않아
 * 형식이 틀린 호출이 「도구 없음·성공」으로 남는다.
 *
 * 읽기 전용 표시는 클라이언트용 힌트일 뿐이다. 실제로 막는 것은 인증 필터의 판정, 쓰기 도구의 위임 허용 판정, 도구가 부르는
 * 서비스다.
 */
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

    /**
     * 쓰기 도구를 만든다(APP-1461). 할 일 변경을 허용하지 않은 위임이면 [handler] 를 부르기 전에 거절한다 — 허용은 연결할 때 사람이
     * 고른다. 같은 호출을 다시 보내면 한 번 더 반영되므로 멱등이 아니다고 알린다. [destructive] 는 MCP 정의대로 있는 값을 덮어쓰는가다
     * — 더하기만 하는 만들기는 거짓, 지금 값을 바꾸는 고치기는 참이다.
     */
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

    /**
     * 에이전트가 고쳐 다시 부를 수 있는 거절을 고정 문구로 옮긴다. 예외 메시지는 싣지 않는다. 여기 없는 업무 예외는
     * 그대로 던져 SDK 의 내부 오류로 끝난다 — 조용히 삼키면 빠진 분기를 아무도 모른다.
     *
     * **「없음」은 하나로 묶는다.** 프로젝트·회의가 없거나 남의 워크스페이스 것이거나, 항목·발화가 없거나 남의 것이면
     * 모두 같은 문구다 — 갈라 답하면 남의 ID 가 있는지 떠볼 수 있다.
     */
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
