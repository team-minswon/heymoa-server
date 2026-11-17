package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.domain.ToolApprovalDecision
import jakarta.validation.constraints.Pattern

data class ResolveToolApprovalRequest(@field:Pattern(regexp = "APPROVED|REJECTED") val decision: String) {
    fun toDecision(): ToolApprovalDecision = ToolApprovalDecision.valueOf(decision)
}
