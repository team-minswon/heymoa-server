package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatScope
import org.springframework.stereotype.Repository

@Repository
class AgentChatRepositoryImpl(private val jpaRepository: AgentChatJpaRepository) : AgentChatRepository {
    override fun save(chat: AgentChat): AgentChat = jpaRepository.save(chat)

    override fun findByIdAndUserId(id: String, userId: String): AgentChat? = jpaRepository.findByIdAndUserId(id, userId)

    override fun findActiveByUserIdAndWorkspaceId(userId: String, workspaceId: String): AgentChat? =
        jpaRepository.findByUserIdAndWorkspaceIdAndScopeAndActiveIsTrue(userId, workspaceId, AgentChatScope.WORKSPACE)

    override fun findActiveByUserIdAndNoteId(userId: String, noteId: String): AgentChat? =
        jpaRepository.findByUserIdAndNoteIdAndScopeAndActiveIsTrue(userId, noteId, AgentChatScope.NOTE)

    override fun flush() = jpaRepository.flush()
}
