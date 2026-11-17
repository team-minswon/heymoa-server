package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ToolApprovalStatus
import java.time.Instant

sealed interface TurnRow {
    val at: Instant

    data class Thinking(val content: String, override val at: Instant) : TurnRow

    data class Tool(
        val content: String,
        val tool: String,
        val decision: String?,
        val status: String?,
        val url: String?,
        val refs: List<ScopeRef>?,
        override val at: Instant,
        val resolves: Resolution? = null,
        val card: ApprovalCard? = null,
    ) : TurnRow

    data class Assistant(val content: String, val refs: List<ScopeRef>, override val at: Instant) : TurnRow

    data class Resolution(val approvalId: String, val decision: ToolApprovalStatus)
}
