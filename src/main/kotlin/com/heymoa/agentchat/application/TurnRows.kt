package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.ScopeRef
import org.springframework.stereotype.Component

/**
 * 구간을 행으로 옮긴다. [TurnFrames]가 구간을 자르면 여기가 그 안을 읽는다.
 *
 * **정산과 히스토리 재구성이 이 한 곳을 쓴다.** 규칙이 두 벌이면 어긋나고, 그 어긋남은 오류를
 * 안 낸다 — 정산 전에 보던 화면과 새로고침한 화면이 달라질 뿐이다.
 *
 * 승인 row 의 등록·확정은 여기 없다. 정산만 하는 일이라
 * [ToolApprovalEventHandler.register]·[ToolApprovalEventHandler.resolve]로 갈라 뒀다.
 */
@Component
class TurnRows(
    private val payloads: AgentChatEventPayloads,
    private val toolApprovalEventHandler: ToolApprovalEventHandler,
) {
    /**
     * [answer]는 부르는 쪽이 정한다 — 정산은 완료면 `message_end.content` 고 그 밖이면 부분 답인데,
     * 히스토리 재구성에는 완료가 없다. 그 갈래까지 여기로 당기면 「아직 자라는 답」과 「굳은 답」이
     * 한 함수 안에서 섞인다.
     */
    fun of(
        chatId: String,
        segment: List<StreamFrame>,
        context: ToolContext,
        answer: String? = null,
        refs: List<ScopeRef> = emptyList(),
        requestedBy: () -> String,
    ): List<TurnRow> {
        val rows = deduped(segment).mapNotNull { frame ->
            when (frame.name) {
                TurnFrames.EVENT_THINKING_DELTA ->
                    payloads.thinkingText(frame.data)?.let { TurnRow.Thinking(it, frame.at) }

                in ToolApprovalEventHandler.APPROVAL_EVENTS ->
                    toolApprovalEventHandler.rowOf(chatId, requestedBy, frame, context)

                else -> null
            }
        }
        // 답은 늘 마지막이다. 답이 있으면 구간도 비어 있지 않다 — 둘이 같은 프레임들에서 나온다.
        return answer?.let { rows + TurnRow.Assistant(it, refs, segment.last().at) } ?: rows
    }

    /**
     * 같은 승인의 확정 프레임이 한 구간에 두 번 올 수 있다 — ai 가 그것을 쓴 뒤 재개 응답이
     * 유실되면 [ResolveToolApprovalService] 가 claim 을 되돌리고 사용자가 다시 누른다. 행은 하나다.
     *
     * 확정을 [ToolApprovalEventHandler.resolve] 로 갈라 내기 전에는 첫 프레임이 승인 상태를
     * 같이 바꿔서 둘째가 저절로 걸러졌다. 이제는 여기서 센다.
     */
    private fun deduped(segment: List<StreamFrame>): List<StreamFrame> {
        val resolved = mutableSetOf<String>()
        return segment.filter { frame ->
            if (frame.name != ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED) return@filter true
            val approvalId = toolApprovalEventHandler.approvalIdOf(frame) ?: return@filter true
            resolved.add(approvalId)
        }
    }
}
