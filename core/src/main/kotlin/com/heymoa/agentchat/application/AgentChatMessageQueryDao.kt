package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatMessageProjection

interface AgentChatMessageQueryDao {
    fun findByChatId(chatId: String): List<AgentChatMessageProjection>
}
