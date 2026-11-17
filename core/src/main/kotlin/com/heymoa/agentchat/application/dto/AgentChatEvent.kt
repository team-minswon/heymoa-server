package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ToolApprovalStatus
import java.time.Instant

sealed interface AgentChatEvent {
    val frame: StreamFrame
    val at: Instant get() = frame.at

    data class ThinkingDelta(override val frame: StreamFrame, val text: String?) : AgentChatEvent

    data class Token(override val frame: StreamFrame, val delta: String?) : AgentChatEvent

    data class MessageEnd(override val frame: StreamFrame, val content: String?, val refs: List<ScopeRef>) :
        AgentChatEvent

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
        val card: ApprovalCard? = null,
    ) : AgentChatEvent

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

    data class Error(override val frame: StreamFrame, val code: String?) : AgentChatEvent

    data class Other(override val frame: StreamFrame) : AgentChatEvent
}

/** `turn_failed`·`turn_cancelled` 는 server 가 쓰고 나머지는 ai 가 씁니다. */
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

    val STREAM_CLOSING = setOf(MESSAGE_END, TURN_FAILED, TURN_CANCELLED, TOOL_APPROVAL_REQUEST)

    val SETTLING = STREAM_CLOSING + ERROR
}
