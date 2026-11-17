package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatTurn

data class AgentChatHistoryResult(
    val messages: List<AgentChatMessageResult>,
    val activeTurn: AgentChatTurn?,
    val lastTurn: AgentChatTurn?,
    val cursor: String?,
    val pendingApproval: PendingApproval?,
)
