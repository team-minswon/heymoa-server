package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatMessage

interface AgentChatMessageRepository {
    fun save(message: AgentChatMessage): AgentChatMessage
}
