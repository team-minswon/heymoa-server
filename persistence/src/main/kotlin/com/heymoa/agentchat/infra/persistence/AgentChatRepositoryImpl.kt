package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatRepository
import com.heymoa.agentchat.domain.AgentChat
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class AgentChatRepositoryImpl(private val jpaRepository: AgentChatJpaRepository) : AgentChatRepository {
    override fun save(chat: AgentChat): AgentChat = jpaRepository.save(chat)

    override fun findById(id: String): AgentChat? = jpaRepository.findByIdOrNull(id)

    override fun findByIdAndUserId(id: String, userId: String): AgentChat? = jpaRepository.findByIdAndUserId(id, userId)

    @Transactional
    override fun touch(chatId: String, now: Instant) {
        jpaRepository.touch(chatId, now)
    }
}
