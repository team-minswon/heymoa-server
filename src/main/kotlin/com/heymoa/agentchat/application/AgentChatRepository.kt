package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat

interface AgentChatRepository {
    fun save(chat: AgentChat): AgentChat

    fun findByIdAndUserId(id: String, userId: String): AgentChat?
}
