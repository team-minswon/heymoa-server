package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatStreamGoneException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.domain.AgentChatTurn
import org.springframework.stereotype.Component

@Component
class AgentChatTurnStreamAccessHandler(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val reader: AgentChatStreamReadPort,
) {
    fun require(userId: String, chatId: String, turnId: String): AgentChatTurn {
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val turn =
            turnRepository.findById(turnId)?.takeIf { it.chatId == chatId } ?: throw AgentChatTurnNotFoundException()
        if (turn.status.terminal && !reader.exists(turnId)) throw AgentChatStreamGoneException()
        return turn
    }
}
