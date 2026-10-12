package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.ToolEventResult

/** role=TOOL 메시지의 구조화된 승인/도구 실행 기록. */
data class ToolEventResponse(
    val tool: String,
    val decision: String?,
    val status: String?,
    val url: String?,
    /** 승인 행만. 그 승인의 카드 내용이라 새로고침 뒤에도 승인·거절된 카드를 다시 그립니다. 결과 행·옛 행·카드 없던 승인은 null 입니다. */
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
