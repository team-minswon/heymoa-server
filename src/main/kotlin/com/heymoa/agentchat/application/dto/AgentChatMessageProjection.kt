package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.ScopeRef
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class AgentChatMessageProjection @QueryProjection constructor(
    val role: AgentChatMessageRole,
    val content: String,
    /** USER 행이 그때 **붙인** 것. 죽은 id 가 섞여 있을 수 있어 읽을 때 재검증한다. */
    val scope: List<ScopeRef>?,
    /** ASSISTANT 행이 **실제로 본** 것. 같은 이유로 재검증한다. */
    val refs: List<ScopeRef>?,
    val toolName: String?,
    val toolDecision: String?,
    val toolStatus: String?,
    val toolUrl: String?,
    val createdAt: Instant,
)
