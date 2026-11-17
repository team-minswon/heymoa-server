package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class TurnRows(private val toolApprovalRepository: ToolApprovalRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun contextOf(chatId: String, events: List<AgentChatEvent>, segment: List<AgentChatEvent>): ToolContext {
        val tool = mutableMapOf<String, String>()
        val args = mutableMapOf<String, String>()
        val label = mutableMapOf<String, String>()
        val target = mutableMapOf<String, ScopeRef>()
        events.forEach { event ->
            when (event) {
                is AgentChatEvent.ToolCallStart -> event.toolCallId?.let { id ->
                    event.tool?.let { tool[id] = it }
                    event.args?.let { args[id] = it }
                    event.label?.let { label[id] = it }
                    event.target?.let { target[id] = it }
                }

                is AgentChatEvent.ApprovalRequest -> event.toolCallId?.let { id -> event.tool?.let { tool[id] = it } }

                else -> Unit
            }
        }
        return ToolContext(tool, args, label, target, fallbackToolOf(chatId, events, segment))
    }

    fun of(
        chatId: String,
        segment: List<AgentChatEvent>,
        context: ToolContext,
        answer: String? = null,
        refs: List<ScopeRef> = emptyList(),
        requestedBy: () -> String,
    ): List<TurnRow> {
        val rows = deduped(segment).mapNotNull { event ->
            when (event) {
                is AgentChatEvent.ThinkingDelta -> event.text?.let { TurnRow.Thinking(it, event.at) }
                is AgentChatEvent.ApprovalResolved -> resolvedRow(chatId, requestedBy, event)
                is AgentChatEvent.CallResult -> resultRow(chatId, event, context)
                else -> null
            }
        }
        return answer?.let { rows + TurnRow.Assistant(it, refs, segment.last().at) } ?: rows
    }

    private fun deduped(segment: List<AgentChatEvent>): List<AgentChatEvent> {
        val resolved = mutableSetOf<String>()
        return segment.filter { event ->
            if (event !is AgentChatEvent.ApprovalResolved || event.decision == null) return@filter true
            val approvalId = event.approvalId ?: return@filter true
            resolved.add(approvalId)
        }
    }

    private fun resolvedRow(
        chatId: String,
        requestedBy: () -> String,
        event: AgentChatEvent.ApprovalResolved,
    ): TurnRow.Tool? {
        val approvalId = event.approvalId
        val decision = event.decision
        if (approvalId == null || decision == null) {
            log.warn("승인 확정 프레임 무시: chatId={}, reason=invalid_payload", chatId)
            return null
        }
        val approval = approvalOf(chatId, approvalId)
        if (approval != null && approval.isResolved) {
            log.warn("승인 확정 프레임 무시: chatId={}, approvalId={}, reason=already_resolved", chatId, approvalId)
            return null
        }
        if (approval == null) {
            log.warn("승인 확정 프레임 행만 생성: chatId={}, approvalId={}, reason=approval_missing", chatId, approvalId)
        }
        val verb = if (decision == ToolApprovalStatus.APPROVED) "승인" else "거절"
        return TurnRow.Tool(
            content = "${requestedBy()}님이 $verb" + (approval?.summary?.let { " → $it" } ?: ""),
            tool = approval?.tool ?: UNKNOWN_TOOL,
            decision = decision.name,
            status = null,
            url = null,
            refs = null,
            at = event.at,
            resolves = approval?.let { TurnRow.Resolution(approvalId, decision) },
            card = approval?.card,
        )
    }

    private fun resultRow(chatId: String, event: AgentChatEvent.CallResult, context: ToolContext): TurnRow.Tool? {
        val status = event.status
        if (status == null) {
            log.warn("도구 결과 프레임 무시: chatId={}, reason=invalid_payload", chatId)
            return null
        }
        val toolCallId = event.toolCallId
        val content = event.summary
            ?: toolCallId?.let { context.label[it] }
            ?: if (status == "success") "도구 실행 성공" else "도구 실행 실패"
        return TurnRow.Tool(
            content = content,
            tool = toolCallId?.let { context.tool[it] } ?: context.fallbackTool ?: UNKNOWN_TOOL,
            decision = null,
            status = status,
            url = event.url,
            refs = toolCallId?.let { context.target[it] }?.let { listOf(it) },
            at = event.at,
        )
    }

    private fun fallbackToolOf(chatId: String, events: List<AgentChatEvent>, segment: List<AgentChatEvent>): String? {
        val card = events.lastOrNull { it is AgentChatEvent.ApprovalRequest && it !in segment }
            as AgentChatEvent.ApprovalRequest?
        val reopened = segment.firstOrNull { it is AgentChatEvent.ApprovalResolved } as AgentChatEvent.ApprovalResolved?
        return card?.takeIf { it.toolCallId != null }?.tool
            ?: reopened?.approvalId?.let { approvalOf(chatId, it)?.tool }
    }

    private fun approvalOf(chatId: String, approvalId: String): ToolApproval? =
        toolApprovalRepository.findById(approvalId)?.takeIf { it.chatId == chatId }

    private companion object {
        const val UNKNOWN_TOOL = "unknown"
    }
}

data class ToolContext(
    val tool: Map<String, String>,
    val args: Map<String, String>,
    val label: Map<String, String>,
    val target: Map<String, ScopeRef>,
    val fallbackTool: String?,
) {
    companion object {
        val EMPTY = ToolContext(emptyMap(), emptyMap(), emptyMap(), emptyMap(), null)
    }
}
