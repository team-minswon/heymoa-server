package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.ScopeRef
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class AppendAgentChatMessageHandler(private val agentChatMessageRepository: AgentChatMessageRepository) {
    @Transactional
    fun appendAssistant(chatId: String, turnId: String, content: String, refs: List<ScopeRef>) {
        agentChatMessageRepository.save(AgentChatMessage.createAssistant(chatId, turnId, content, refs))
    }

    @Transactional
    fun appendThinking(chatId: String, turnId: String, content: String) {
        agentChatMessageRepository.save(AgentChatMessage.createThinking(chatId, turnId, content))
    }

    @Transactional
    fun appendTool(chatId: String, turnId: String, row: TurnRow.Tool) {
        agentChatMessageRepository.save(
            AgentChatMessage.createTool(
                chatId,
                turnId,
                row.content,
                row.tool,
                row.decision,
                row.status,
                row.url,
                row.refs,
                row.card,
            ),
        )
    }
}
