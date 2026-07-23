package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class AgentChatMessageProjection @QueryProjection constructor(
    val role: AgentChatMessageRole,
    val content: String,
    val toolName: String?,
    val toolDecision: String?,
    val toolStatus: String?,
    val toolUrl: String?,
    val createdAt: Instant,
)
