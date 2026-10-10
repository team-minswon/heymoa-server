package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.domain.ToolApprovalDecision
import jakarta.validation.constraints.Pattern

data class ResolveToolApprovalRequest(
    // 계약상 decision은 "APPROVED"|"REJECTED"다. Jackson enum 매핑 대신 String + @Pattern으로
    // 400 처리한다 (CreateAgentChatRequest.scope와 같은 관례).
    @field:Pattern(regexp = "APPROVED|REJECTED") val decision: String,
) {
    /** `@Pattern` 을 지난 값만 부릅니다. 계약 문자열은 그대로 두고 안쪽에서는 열거형으로 넘깁니다. */
    fun toDecision(): ToolApprovalDecision = ToolApprovalDecision.valueOf(decision)
}
