package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.domain.AgentChat
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class CreateAgentChatRequest(
    @field:Size(min = 13, max = 13) val noteId: String?,
    @field:Size(max = AgentChat.MAX_TITLE_LENGTH) val title: String?,
)

data class SendAgentChatMessageRequest(@field:NotBlank val message: String)
