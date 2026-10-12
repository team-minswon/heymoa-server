package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 구간을 행으로 옮긴다. [TurnFrames] 가 구간을 자르면 여기가 그 안을 읽는다. 읽기만 한다.
 *
 * 정산과 히스토리 재구성이 이 한 곳을 쓴다. 규칙이 두 벌이면 정산 전에 보던 화면과 새로고침한
 * 화면이 갈리고, 그 어긋남은 오류를 안 낸다.
 *
 * 필수 필드가 빠진 프레임은 WARN 후 행을 안 만든다. 프레임 하나 때문에 정산이 통째로 죽으면
 * 그 턴의 답이 하나도 안 남는다.
 */
@Component
class TurnRows(private val toolApprovalRepository: ToolApprovalRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 턴 전체에서 모은 `toolCallId` 별 부속. 구간이 아니라 턴 전체를 본다 — 재개 구간에는
     * `tool_call_start` 가 안 오므로 앞 구간을 봐야 결과의 도구 이름이 나온다.
     */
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

    /**
     * [answer] 는 부르는 쪽이 정한다 — 정산은 완료면 `message_end.content` 고 그 밖이면 부분 답인데,
     * 히스토리 재구성에는 완료가 없다.
     *
     * [requestedBy] 가 함수인 이유: 이름 조회는 확정 프레임에만 필요한데 대부분의 구간에는 없다.
     */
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
        // 답은 늘 마지막이다. 답이 있으면 구간도 비어 있지 않다 — 둘이 같은 프레임들에서 나온다.
        return answer?.let { rows + TurnRow.Assistant(it, refs, segment.last().at) } ?: rows
    }

    /**
     * 같은 승인의 확정 프레임이 한 구간에 두 번 올 수 있다 — ai 가 그것을 쓴 뒤 재개 응답이
     * 유실되면 claim 이 되돌려지고 사용자가 다시 누른다. 행은 하나다.
     *
     * 행을 못 만드는 프레임(decision 이 계약 밖)은 세지 않는다. 세면 뒤의 성한 프레임이 걸러져
     * 승인이 확정되지 않는다.
     */
    private fun deduped(segment: List<AgentChatEvent>): List<AgentChatEvent> {
        val resolved = mutableSetOf<String>()
        return segment.filter { event ->
            if (event !is AgentChatEvent.ApprovalResolved || event.decision == null) return@filter true
            val approvalId = event.approvalId ?: return@filter true
            resolved.add(approvalId)
        }
    }

    /**
     * 확정 행. 쓰는 쪽과 읽는 쪽이 같은 문구를 내야 새로고침에서 글자가 안 바뀐다.
     *
     * 이미 확정된 승인이면 행을 안 만든다 — 앞 구간을 정산한 쪽이 이미 넣었다. 재개 응답이 유실돼
     * 사용자가 다시 누르면 같은 확정 프레임이 다음 카드 뒤에 한 번 더 올 수 있다.
     * row 가 아예 없는 것(재시작으로 등록 유실)은 다르다. 행은 남긴다.
     */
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
        // 끝났다고 화면의 글자가 바뀌면 안 된다. 도는 동안 서 있던 것은 `tool_call_start` 의 한 줄이고,
        // 히스토리로 넘어가면 이 행이 그 자리를 대신한다. 조회 도구의 결과에는 summary 가 안 실리므로
        // 그 한 줄을 그대로 쓴다. 결과가 할 말이 있으면(쓰기 도구) 그쪽이 이긴다.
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

    /**
     * 재개 구간의 결과가 귀속될 도구. 그 구간을 연 카드의 도구다.
     *
     * 카드 프레임이 먼저다. 그런데 없을 수 있다 — 승인 대기에는 상한이 없는데 스트림 TTL 은 600초라,
     * 10분 넘게 기다린 승인은 앞 구간이 통째로 걷힌 뒤에 재개된다. 그때는 재개를 연
     * `tool_approval_resolved` 가 가리키는 승인 row 를 본다. 스트림에서 못 찾을 때만 DB 를 본다.
     */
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

/** [TurnRows.contextOf] 가 턴 전체에서 걷어 온 것. 행을 만드는 쪽이 이것만 들면 된다. */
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
