package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatMessageRole
import org.springframework.data.jpa.repository.JpaRepository

interface AgentChatMessageJpaRepository : JpaRepository<AgentChatMessage, String> {
    fun findFirstByTurnIdAndRoleOrderByCreatedAtAsc(turnId: String, role: AgentChatMessageRole): AgentChatMessage?

    fun deleteByTurnId(turnId: String)
}
