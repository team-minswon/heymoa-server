package com.heymoa.agentchat.presentation.api.dto

data class CreateAgentChatRequest(val noteId: String?, val title: String?)

data class SendAgentChatMessageRequest(val message: String)
