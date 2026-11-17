package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ApprovalCard

data class PendingApproval(
    val approvalId: String,
    val tool: String,
    val summary: String?,
    val args: String?,
    val card: ApprovalCard? = null,
)
