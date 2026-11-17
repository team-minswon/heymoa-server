package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import java.time.Instant

data class AgentChatMessageProjection(
    val turnId: String?,
    val role: AgentChatMessageRole,
    val content: String,
    val scope: List<ScopeRef>?,
    val refs: List<ScopeRef>?,
    val toolName: String?,
    val toolDecision: String?,
    val toolStatus: String?,
    val toolUrl: String?,
    val createdAt: Instant,
    val toolCard: ApprovalCard? = null,
)
