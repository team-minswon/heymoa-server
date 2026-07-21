package com.heymoa.agentchat.infra.ai.dto

data class AgentChatMessageApiRequest(
    val message: String,
    val noteId: String?,
    val toolCredentials: Map<String, String>,
)
