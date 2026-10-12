package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ToolApprovalStatus
import java.time.Instant

/**
 * 턴 스트림 프레임 하나를 읽은 것. 종류는 프레임 이름이 정하고, 필드는 payload 가 계약을 어기면 null 이다.
 * 만드는 곳은 [com.heymoa.agentchat.application.AgentChatEventParser] 하나다.
 */
sealed interface AgentChatEvent {
    val frame: StreamFrame
    val at: Instant get() = frame.at

    /** 공백만 있으면 null — 화면에 아무것도 안 뜬다. 원문을 다듬지 않는다. */
    data class ThinkingDelta(override val frame: StreamFrame, val text: String?) : AgentChatEvent

    /** 공백도 그대로 둔다. 이어 붙인 뒤에 비었는지 본다. */
    data class Token(override val frame: StreamFrame, val delta: String?) : AgentChatEvent

    data class MessageEnd(override val frame: StreamFrame, val content: String?, val refs: List<ScopeRef>) :
        AgentChatEvent

    /** [args] 는 해석하지 않은 JSON 객체 문자열이다. 승인 행에 그대로 굳는다. */
    data class ToolCallStart(
        override val frame: StreamFrame,
        val toolCallId: String?,
        val tool: String?,
        val args: String?,
        val label: String?,
        val target: ScopeRef?,
    ) : AgentChatEvent

    data class ApprovalRequest(
        override val frame: StreamFrame,
        val approvalId: String?,
        val toolCallId: String?,
        val tool: String?,
        val summary: String?,
        /** 계약 밖이면 null 이다. 없어도 승인은 [summary] 로 묻는다. */
        val card: ApprovalCard? = null,
    ) : AgentChatEvent

    /** [decision] 은 `APPROVED`·`REJECTED` 만 든다. 그 밖의 값이면 null 이다. */
    data class ApprovalResolved(
        override val frame: StreamFrame,
        val approvalId: String?,
        val decision: ToolApprovalStatus?,
    ) : AgentChatEvent

    data class CallResult(
        override val frame: StreamFrame,
        val toolCallId: String?,
        val status: String?,
        val summary: String?,
        val url: String?,
    ) : AgentChatEvent

    /**
     * ai 의 `error`. [code] 는 ai 의 문자열 그대로이고 `[A-Z][A-Z0-9_]{0,63}` 형식일 때만 든다 —
     * 그 밖(없음·문자열이 아님·형식 위반)은 null. 턴의 실패 코드는 이 값을 근거로 server 가 정한다.
     */
    data class Error(override val frame: StreamFrame, val code: String?) : AgentChatEvent

    /** 행을 만들지 않는 프레임. `message_start`·`turn_failed`·`turn_cancelled` 와 모르는 이름이다. */
    data class Other(override val frame: StreamFrame) : AgentChatEvent
}

/** 턴 스트림의 이벤트 이름. `turn_failed`·`turn_cancelled` 는 server 가 쓰고 나머지는 ai 가 쓴다. */
object AgentChatEventNames {
    const val THINKING_DELTA = "thinking_delta"
    const val TOKEN = "token"
    const val MESSAGE_END = "message_end"
    const val ERROR = "error"
    const val TOOL_CALL_START = "tool_call_start"
    const val TOOL_APPROVAL_REQUEST = "tool_approval_request"
    const val TOOL_APPROVAL_RESOLVED = "tool_approval_resolved"
    const val TOOL_CALL_RESULT = "tool_call_result"
    const val TURN_FAILED = "turn_failed"
    const val TURN_CANCELLED = "turn_cancelled"

    /**
     * 스트림을 닫는 프레임. 이것을 보내면 리더가 나간다.
     *
     * 승인 카드가 여기 있는 것은 그것이 그 구간의 마지막 프레임이라서다. 없으면 브라우저가 더 올 것
     * 없는 연결에 절대 상한까지 매달린다. `error` 는 없다 — 정산이 뒤에 `turn_failed` 를 쓰므로
     * `error` 에서 닫으면 화면이 실패 코드를 못 받는다.
     */
    val STREAM_CLOSING = setOf(MESSAGE_END, TURN_FAILED, TURN_CANCELLED, TOOL_APPROVAL_REQUEST)

    /** 리더가 보내기 전에 정산을 부르는 프레임. `error` 는 정산은 부르되 닫지는 않는다. */
    val SETTLING = STREAM_CLOSING + ERROR
}
