package com.heymoa.agentchat.presentation.api.dto

import jakarta.validation.constraints.Pattern

data class ResolveToolApprovalRequest(
    // 계약상 decision은 "APPROVED"|"REJECTED"다. Jackson enum 매핑 대신 String + @Pattern으로
    // 400 처리한다 (CreateAgentChatRequest.scope와 같은 관례).
    @field:Pattern(regexp = "APPROVED|REJECTED") val decision: String,
)
