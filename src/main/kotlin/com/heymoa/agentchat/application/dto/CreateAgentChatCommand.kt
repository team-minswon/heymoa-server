package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatScope

data class CreateAgentChatCommand(
    val scope: AgentChatScope,
    val workspaceId: String?,
    val noteId: String?,
    val title: String?,
)
