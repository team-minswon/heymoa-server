package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.NoteSharedChatMessageProjection
import com.heymoa.agentchat.application.dto.PendingToolApprovalResult

interface NoteSharedChatQueryDao {
    fun findMessagesByChatId(chatId: String): List<NoteSharedChatMessageProjection>

    /** 승인 대기 중인 최신 1건. 계약상 단건 노출이라 정렬 + limit(1)을 DB에서 끝낸다. */
    fun findPendingApproval(chatId: String): PendingToolApprovalResult?
}
