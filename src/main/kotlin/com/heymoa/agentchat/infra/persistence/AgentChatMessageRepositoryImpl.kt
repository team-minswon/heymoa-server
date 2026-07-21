package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatMessageRepository
import com.heymoa.agentchat.domain.AgentChatMessage
import org.springframework.stereotype.Repository

@Repository
class AgentChatMessageRepositoryImpl(private val jpaRepository: AgentChatMessageJpaRepository) :
    AgentChatMessageRepository {
    override fun save(message: AgentChatMessage): AgentChatMessage = jpaRepository.save(message)
}
