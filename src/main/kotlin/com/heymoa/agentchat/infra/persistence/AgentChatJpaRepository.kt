package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChat
import org.springframework.data.jpa.repository.JpaRepository

interface AgentChatJpaRepository : JpaRepository<AgentChat, String> {
    fun findByIdAndUserId(id: String, userId: String): AgentChat?
}
