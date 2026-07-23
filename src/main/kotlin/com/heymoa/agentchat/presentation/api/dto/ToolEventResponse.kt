package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.ToolEventResult

/** role=TOOL 메시지의 구조화된 승인/도구 실행 기록 — 개인·공유 히스토리 공용. */
data class ToolEventResponse(val tool: String, val decision: String?, val status: String?, val url: String?) {
    companion object {
        fun from(result: ToolEventResult): ToolEventResponse = ToolEventResponse(
            tool = result.tool,
            decision = result.decision,
            status = result.status,
            url = result.url,
        )
    }
}
