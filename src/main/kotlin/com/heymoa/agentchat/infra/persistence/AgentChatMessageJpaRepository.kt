package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatMessage
import org.springframework.data.jpa.repository.JpaRepository

interface AgentChatMessageJpaRepository : JpaRepository<AgentChatMessage, String>
