package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ApprovalCard

data class ToolEventResult(
    val tool: String,
    val decision: String?,
    val status: String?,
    val url: String?,
    val card: ApprovalCard? = null,
)
