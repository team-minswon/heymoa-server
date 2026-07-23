package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatMessageRole
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** 표시용 메시지 tee 저장. 유저 메시지와 최종 assistant 메시지 저장에 공용. */
@Component
class AppendAgentChatMessageHandler(private val agentChatMessageRepository: AgentChatMessageRepository) {
    @Transactional
    fun append(chatId: String, role: AgentChatMessageRole, content: String) {
        agentChatMessageRepository.save(AgentChatMessage.create(chatId, role, content))
    }

    @Transactional
    fun appendTool(
        chatId: String,
        content: String,
        toolName: String,
        toolDecision: String?,
        toolStatus: String?,
        toolUrl: String?,
    ) {
        agentChatMessageRepository.save(
            AgentChatMessage.createTool(chatId, content, toolName, toolDecision, toolStatus, toolUrl),
        )
    }
}
