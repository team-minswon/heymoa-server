package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.NoteSharedChatMessageResult
import com.heymoa.agentchat.application.dto.NoteSharedChatResult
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
            lock = NoteSharedChatLockResponse(locked = result.locked, lockedBy = result.lockedBy),
            messages = result.messages.map(NoteSharedChatMessageResponse::from),
        )
    }
}

data class NoteSharedChatLockResponse(
    val locked: Boolean,
    val lockedBy: String?,
    // APP-107(승인 중계) 자리 — 서버가 아직 승인 대기를 보관하지 않아 항상 null이다.
    val pendingApproval: Any? = null,
)

data class NoteSharedChatMessageResponse(
    val messageId: String,
    val role: NoteSharedChatMessageRole,
    val authorName: String?,
    val content: String,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: NoteSharedChatMessageResult): NoteSharedChatMessageResponse = NoteSharedChatMessageResponse(
            messageId = result.messageId,
            role = result.role,
            authorName = result.authorName,
            content = result.content,
            createdAt = result.createdAt,
        )
    }
}
