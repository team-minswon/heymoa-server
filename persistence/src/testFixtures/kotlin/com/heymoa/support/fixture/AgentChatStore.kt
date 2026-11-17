package com.heymoa.support.fixture

import com.heymoa.agentchat.application.AgentChatRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class AgentChatStore(
    private val chatRepository: AgentChatRepository,
    private val chatJpaRepository: AgentChatJpaRepository,
) {
    fun saveAndFlush(chat: AgentChat): AgentChat = chatRepository.save(chat).also { chatJpaRepository.flush() }

    fun findById(id: String): Optional<AgentChat> = Optional.ofNullable(chatRepository.findById(id))

    fun findByIdOrNull(id: String): AgentChat? = chatRepository.findById(id)

    fun findAll(): List<AgentChat> = chatJpaRepository.findAll().map { it.toDomain() }

    fun deleteById(id: String) = chatJpaRepository.deleteById(id)

    fun flush() = chatJpaRepository.flush()
}
