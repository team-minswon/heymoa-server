package com.heymoa.agentdelegation.presentation.mcp

/** SDK 서블릿이 처리를 끝까지 기다렸다 응답하므로(`Mono.block`) 필터가 체인에서 돌아왔을 때 이미 채워져 있습니다. */
class McpRequestUsage {
    var toolName: String? = null
    var resultCount: Int? = null
    var toolFailed: Boolean = false

    companion object {
        const val ATTRIBUTE = "heymoa.mcp.usage"
        const val ACTIVE_DELEGATION_ATTRIBUTE = "heymoa.mcp.activeDelegation"
    }
}
