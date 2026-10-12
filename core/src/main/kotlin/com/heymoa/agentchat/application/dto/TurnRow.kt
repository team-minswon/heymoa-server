package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ToolApprovalStatus
import java.time.Instant

/**
 * 구간 하나가 만드는 행. 만드는 규칙은 [com.heymoa.agentchat.application.TurnRows] 에 있다.
 *
 * [at]은 이 행을 만든 프레임의 시각이다. 정산은 안 쓴다 — 저장되는 행은 감사 필드가 채운다.
 */
sealed interface TurnRow {
    val at: Instant

    data class Thinking(val content: String, override val at: Instant) : TurnRow

    /** [resolves] 는 이 행이 확정하는 승인이다. 행을 만들 때 아직 확정되지 않은 이 대화의 승인일 때만 있다. */
    data class Tool(
        val content: String,
        val tool: String,
        val decision: String?,
        val status: String?,
        val url: String?,
        val refs: List<ScopeRef>?,
        override val at: Instant,
        val resolves: Resolution? = null,
        /** 승인 행만. 그 승인의 카드 내용이라 새로고침 뒤에도 결정된 카드를 다시 그린다. */
        val card: ApprovalCard? = null,
    ) : TurnRow

    data class Assistant(val content: String, val refs: List<ScopeRef>, override val at: Instant) : TurnRow

    data class Resolution(val approvalId: String, val decision: ToolApprovalStatus)
}
