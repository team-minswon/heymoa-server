package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatMessageRole
import org.springframework.data.jpa.repository.JpaRepository

interface AgentChatMessageJpaRepository : JpaRepository<AgentChatMessageEntity, String> {
    fun findFirstByTurnIdAndRoleOrderByCreatedAtAsc(turnId: String, role: AgentChatMessageRole): AgentChatMessageEntity?

    fun deleteByTurnId(turnId: String)
}
