package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import java.time.Instant

data class NoteSharedChatResult(
    val chatId: String,
    val locked: Boolean,
    val lockedBy: String?,
    val messages: List<NoteSharedChatMessageResult>,
)

data class NoteSharedChatMessageResult(
    val messageId: String,
    val role: NoteSharedChatMessageRole,
    val authorName: String?,
    val content: String,
    val createdAt: Instant,
) {
    companion object {
        fun from(projection: NoteSharedChatMessageProjection): NoteSharedChatMessageResult =
            NoteSharedChatMessageResult(
                messageId = projection.messageId,
                role = projection.role,
                authorName = projection.authorName,
                content = projection.content,
                createdAt = projection.createdAt,
            )
    }
}
