package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ScopeRef
import java.time.Instant

/**
 * 구간 하나가 만드는 행. 만드는 규칙은 [com.heymoa.agentchat.application.TurnRows] 에 있다.
 *
 * [at]은 이 행을 만든 프레임의 시각이다. 정산은 안 쓴다 — 저장되는 행은 감사 필드가 채운다.
 */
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
    ) : TurnRow

    data class Assistant(val content: String, val refs: List<ScopeRef>, override val at: Instant) : TurnRow
}
