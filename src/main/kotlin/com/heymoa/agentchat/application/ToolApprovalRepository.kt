package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval

interface ToolApprovalRepository {
    fun save(approval: ToolApproval): ToolApproval

    fun findById(id: String): ToolApproval?

    fun findAllPendingByChatId(chatId: String): List<ToolApproval>

    fun findLatestByChatId(chatId: String): ToolApproval?
}
