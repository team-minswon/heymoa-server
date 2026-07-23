package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.NoteSharedChatMessageResult
import com.heymoa.agentchat.application.dto.NoteSharedChatResult
import com.heymoa.agentchat.application.dto.PendingToolApprovalResult
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import java.time.Instant

data class NoteSharedChatResponse(
    val chatId: String,
    val lock: NoteSharedChatLockResponse,
    val messages: List<NoteSharedChatMessageResponse>,
) {
    companion object {
        fun from(result: NoteSharedChatResult): NoteSharedChatResponse = NoteSharedChatResponse(
            chatId = result.chatId,
            lock = NoteSharedChatLockResponse(
                locked = result.locked,
                lockedBy = result.lockedBy,
                pendingApproval = result.pendingApproval?.let(PendingToolApprovalResponse::from),
            ),
            messages = result.messages.map(NoteSharedChatMessageResponse::from),
        )
    }
}

data class NoteSharedChatLockResponse(
    val locked: Boolean,
    val lockedBy: String?,
    val pendingApproval: PendingToolApprovalResponse?,
)

/** 승인 대기 중이면 관전자 표시용 정보 — "OO님이"는 lockedBy가 제공한다. */
data class PendingToolApprovalResponse(val approvalId: String, val tool: String, val summary: String?) {
    companion object {
        fun from(result: PendingToolApprovalResult): PendingToolApprovalResponse = PendingToolApprovalResponse(
            approvalId = result.approvalId,
            tool = result.tool,
            summary = result.summary,
        )
    }
}

data class NoteSharedChatMessageResponse(
    val messageId: String,
    val role: NoteSharedChatMessageRole,
    val authorName: String?,
    val content: String,
    val toolEvent: ToolEventResponse?,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: NoteSharedChatMessageResult): NoteSharedChatMessageResponse = NoteSharedChatMessageResponse(
            messageId = result.messageId,
            role = result.role,
            authorName = result.authorName,
            content = result.content,
            toolEvent = result.toolEvent?.let(ToolEventResponse::from),
            createdAt = result.createdAt,
        )
    }
}
