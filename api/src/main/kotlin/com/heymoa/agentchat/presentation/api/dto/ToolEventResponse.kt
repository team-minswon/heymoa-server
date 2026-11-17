package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.ToolEventResult

data class ToolEventResponse(
    val tool: String,
    val decision: String?,
    val status: String?,
    val url: String?,
    /** 승인 행만 있습니다. 결과 행·옛 행·카드 없던 승인은 null 입니다. */
    val card: ApprovalCardResponse?,
) {
    companion object {
        fun from(result: ToolEventResult): ToolEventResponse = ToolEventResponse(
            tool = result.tool,
            decision = result.decision,
            status = result.status,
            url = result.url,
            card = result.card?.let(ApprovalCardResponse::from),
        )
    }
}
