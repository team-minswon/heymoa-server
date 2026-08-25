package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatRepository
import com.heymoa.agentchat.domain.AgentChat
import org.springframework.stereotype.Repository

@Repository
class AgentChatRepositoryImpl(private val jpaRepository: AgentChatJpaRepository) : AgentChatRepository {
    override fun save(chat: AgentChat): AgentChat = jpaRepository.save(chat)

    override fun findByIdAndUserId(id: String, userId: String): AgentChat? = jpaRepository.findByIdAndUserId(id, userId)

    override fun findActiveByUserIdAndWorkspaceId(userId: String, workspaceId: String): AgentChat? =
        jpaRepository.findByUserIdAndWorkspaceIdAndActiveIsTrue(userId, workspaceId)

    override fun flush() = jpaRepository.flush()
}
