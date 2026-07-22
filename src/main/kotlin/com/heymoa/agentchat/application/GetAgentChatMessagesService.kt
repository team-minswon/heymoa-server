package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentChatMessagesService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val agentChatMessageQueryDao: AgentChatMessageQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, chatId: String): List<AgentChatMessageResult> {
        agentChatAccessHandler.requireOwnedChat(userId, chatId)
        return agentChatMessageQueryDao.findByChatId(chatId).map(AgentChatMessageResult::from)
    }
}
