package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ApprovalCard

/**
 * 돌아온 화면이 카드를 다시 그리는 값.
 *
 * [args]가 여기 있는 이유가 재진입이다. 라이브 화면은 그 값을 `tool_call_start` 에서 받지만,
 * 카드를 띄운 채 나갔다 돌아오면 그 프레임은 이미 버퍼에서 밀려났다.
 */
data class PendingApproval(
    val approvalId: String,
    val tool: String,
    val summary: String?,
    val args: String?,
    val card: ApprovalCard? = null,
)
