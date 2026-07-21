package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import org.springframework.stereotype.Component

/** 채팅 세션 소유자 검증을 담당하는 재사용 컴포넌트. */
@Component
class AgentChatAccessHandler(private val agentChatRepository: AgentChatRepository) {
    fun requireOwnedChat(userId: String, chatId: String): AgentChat =
        agentChatRepository.findByIdAndUserId(chatId, userId) ?: throw AgentChatNotFoundException()
}
