package com.heymoa.agentchat.infra.ai.dto

data class AgentChatMessageApiRequest(
    val message: String,
    val scope: String,
    val chatKind: String,
    val workspaceId: String,
    val noteId: String?,
    val requestedBy: String,
    val toolCredentials: Map<String, String>,
)
