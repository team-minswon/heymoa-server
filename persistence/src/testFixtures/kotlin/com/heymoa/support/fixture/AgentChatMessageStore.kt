package com.heymoa.support.fixture

import com.heymoa.agentchat.application.AgentChatMessageRepository
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import org.springframework.stereotype.Component

@Component
class AgentChatMessageStore(
    private val messageRepository: AgentChatMessageRepository,
    private val messageJpaRepository: AgentChatMessageJpaRepository,
) {
    fun saveAndFlush(message: AgentChatMessage): AgentChatMessage =
        messageRepository.save(message).also { messageJpaRepository.flush() }

    fun findAll(): List<AgentChatMessage> = messageJpaRepository.findAll().map { it.toDomain() }
}
