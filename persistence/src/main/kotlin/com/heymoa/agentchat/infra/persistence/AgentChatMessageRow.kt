package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.dto.AgentChatMessageProjection
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class AgentChatMessageRow @QueryProjection constructor(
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
    val toolCard: ApprovalCard?,
) {
    fun toProjection(): AgentChatMessageProjection = AgentChatMessageProjection(
        turnId,
        role,
        content,
        scope,
        refs,
        toolName,
        toolDecision,
        toolStatus,
        toolUrl,
        createdAt,
        toolCard,
    )
}
