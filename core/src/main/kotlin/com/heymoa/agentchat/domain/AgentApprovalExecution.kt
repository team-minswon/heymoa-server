package com.heymoa.agentchat.domain

class AgentApprovalExecution(
    val approvalId: String,
    val itemKey: String,
    val statusCode: Int?,
    val response: String?,
) {
    companion object {
        const val SINGLE_ITEM_KEY = "single"
    }
}
