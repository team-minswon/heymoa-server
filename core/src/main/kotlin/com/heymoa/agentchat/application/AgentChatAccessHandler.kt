package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component

@Component
class AgentChatAccessHandler(
    private val agentChatRepository: AgentChatRepository,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
) {
    fun requireOwnedChat(userId: String, chatId: String): AgentChat =
        agentChatRepository.findByIdAndUserId(chatId, userId) ?: throw AgentChatNotFoundException()

    fun requireOwnedChatWithCurrentMembership(userId: String, chatId: String): AgentChat {
        val chat = requireOwnedChat(userId, chatId)
        workspaceAccessHandler.requireMember(chat.workspaceId, userId)
        return chat
    }
}
