package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatScope
import org.springframework.data.jpa.repository.JpaRepository

interface AgentChatJpaRepository : JpaRepository<AgentChat, String> {
    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    fun findByUserIdAndWorkspaceIdAndScopeAndActiveIsTrue(
        userId: String,
        workspaceId: String,
        scope: AgentChatScope,
    ): AgentChat?

    fun findByUserIdAndNoteIdAndScopeAndActiveIsTrue(userId: String, noteId: String, scope: AgentChatScope): AgentChat?
}
