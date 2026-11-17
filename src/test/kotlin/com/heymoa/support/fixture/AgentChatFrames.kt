package com.heymoa.support.fixture

import tools.jackson.module.kotlin.jacksonObjectMapper

data class Frame(val name: String, val data: String)

object AgentChatFrames {
    private val json = jacksonObjectMapper()

    fun messageStart(messageId: String = "m1"): Frame = frame("message_start", mapOf("messageId" to messageId))

    fun token(delta: String): Frame = frame("token", mapOf("delta" to delta))

    fun thinking(text: String): Frame = frame("thinking_delta", mapOf("text" to text))

    fun toolCallStart(
        toolCallId: String,
        tool: String,
        args: Map<String, Any?>? = null,
        summary: String? = null,
        target: Map<String, String>? = null,
    ): Frame = frame(
        "tool_call_start",
        mapOf("toolCallId" to toolCallId, "tool" to tool, "args" to args, "summary" to summary, "target" to target),
    )

    fun toolApprovalRequest(
        approvalId: String?,
        toolCallId: String,
        tool: String,
        summary: String? = null,
        card: Map<String, Any?>? = null,
    ): Frame = frame(
        "tool_approval_request",
        mapOf(
            "approvalId" to approvalId,
            "toolCallId" to toolCallId,
            "tool" to tool,
            "summary" to summary,
            "card" to card,
        ),
    )

    fun toolApprovalResolved(approvalId: String, decision: String): Frame =
        frame("tool_approval_resolved", mapOf("approvalId" to approvalId, "decision" to decision))

    fun toolCallResult(toolCallId: String, status: String, url: String? = null, summary: String? = null): Frame = frame(
        "tool_call_result",
        mapOf("toolCallId" to toolCallId, "status" to status, "url" to url, "summary" to summary),
    )

    fun messageEnd(content: String, refs: List<Pair<String, String>> = emptyList(), messageId: String = "m1"): Frame =
        frame(
            "message_end",
            mapOf(
                "messageId" to messageId,
                "content" to content,
                "refs" to refs.map { (kind, id) -> mapOf("kind" to kind, "id" to id) },
            ),
        )

    fun error(code: String = "LLM_PROVIDER_ERROR", message: String = "장애"): Frame =
        frame("error", mapOf("code" to code, "message" to message))

    fun turnCancelled(turnId: String): Frame = frame("turn_cancelled", mapOf("turnId" to turnId))

    private fun frame(name: String, fields: Map<String, Any?>): Frame =
        Frame(name, json.writeValueAsString(fields.filterValues { it != null }))
}
