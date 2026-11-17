package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import java.time.Instant

data class AgentChatSummary(
    val chatId: String,
    val title: String,
    val titleSource: AgentChatTitleSource,
    val updatedAt: Instant,
    val runningTurn: RunningTurn?,
)

data class RunningTurn(val turnId: String, val status: AgentChatTurnStatus)
