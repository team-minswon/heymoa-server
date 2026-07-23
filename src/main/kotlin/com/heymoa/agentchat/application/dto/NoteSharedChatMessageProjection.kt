package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NoteSharedChatMessageProjection @QueryProjection constructor(
    val messageId: String,
    val role: NoteSharedChatMessageRole,
    val authorName: String?,
    val content: String,
    val toolName: String?,
    val toolDecision: String?,
    val toolStatus: String?,
    val toolUrl: String?,
    val createdAt: Instant,
)
