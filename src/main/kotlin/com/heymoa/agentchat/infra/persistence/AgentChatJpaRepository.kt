package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChat
import org.springframework.data.jpa.repository.JpaRepository

interface AgentChatJpaRepository : JpaRepository<AgentChat, String> {
    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    /** 축이 하나로 줄었다 — 예전에는 노트 축과 워크스페이스 축에 각각 찾는 메서드가 있었다. */
    fun findByUserIdAndWorkspaceIdAndActiveIsTrue(userId: String, workspaceId: String): AgentChat?
}
