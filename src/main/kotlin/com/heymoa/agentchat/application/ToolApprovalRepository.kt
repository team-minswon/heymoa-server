package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval

interface ToolApprovalRepository {
    fun save(approval: ToolApproval): ToolApproval

    fun findById(id: String): ToolApproval?

    fun findAllPendingByChatId(chatId: String): List<ToolApproval>

    /** PENDING일 때만 EXPIRED로 전이(원자적 조건부 UPDATE). 전이했으면 true. */
    fun expireIfPending(id: String): Boolean
}
