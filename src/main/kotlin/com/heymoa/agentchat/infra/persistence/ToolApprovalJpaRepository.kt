package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.springframework.data.jpa.repository.JpaRepository

interface ToolApprovalJpaRepository : JpaRepository<ToolApproval, String> {
    fun findAllByChatIdAndStatus(chatId: String, status: ToolApprovalStatus): List<ToolApproval>

    fun findFirstByChatIdOrderByCreatedAtDesc(chatId: String): ToolApproval?
}
