package com.heymoa.agentchat.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus

/**
 * 정산이 스트림을 읽는 규칙 셋. 상태가 없어 순수 함수로 둔다 — 구간 경계가 틀리면 승인 있는
 * 턴의 행이 두 번 생기는데, 그것을 DB 없이 검사할 수 있어야 한다.
 */
object TurnFrames {
    private val json = ObjectMapper()

    /** 종료 프레임이 정하는 상태. 아직 도는 턴이면 null. */
    fun terminalStatusOf(frame: StreamFrame): AgentChatTurnStatus? = when (frame.name) {
        EVENT_MESSAGE_END -> AgentChatTurnStatus.COMPLETED
        EVENT_ERROR -> AgentChatTurnStatus.FAILED
        ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST -> AgentChatTurnStatus.WAITING_APPROVAL
        else -> null
    }

    /**
     * 이번 정산이 행을 만드는 구간. 승인 카드가 경계다.
     *
     * - `WAITING_APPROVAL`(꼬리가 카드): 직전 카드 다음부터 이번 카드까지
     * - 그 밖: 마지막 카드 다음부터 끝까지. 카드가 없으면 처음부터
     */
    fun segmentOf(frames: List<StreamFrame>, status: AgentChatTurnStatus): List<StreamFrame> {
        val cards = frames.indices.filter { frames[it].name == ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST }
        return if (status == AgentChatTurnStatus.WAITING_APPROVAL) {
            val previous = cards.getOrNull(cards.size - 2) ?: -1
            frames.subList(previous + 1, frames.size)
        } else {
            frames.subList((cards.lastOrNull() ?: -1) + 1, frames.size)
        }
    }

    /** 구간 안 `token` 델타를 이어 붙인 것. 공백만이면 null — 행을 만들지 않는다. */
    fun partialAnswerOf(segment: List<StreamFrame>): String? = segment
        .filter { it.name == EVENT_TOKEN }
        .mapNotNull { deltaOf(it.data) }
        .joinToString("")
        .takeIf { it.isNotBlank() }

    private fun deltaOf(data: String): String? = runCatching { json.readTree(data).path("delta") }
        .getOrNull()
        ?.takeIf { it.isTextual }
        ?.asText()

    const val EVENT_MESSAGE_END = "message_end"
    const val EVENT_ERROR = "error"
    const val EVENT_TOKEN = "token"
    const val EVENT_THINKING_DELTA = "thinking_delta"
    const val EVENT_TURN_FAILED = "turn_failed"
    const val EVENT_TURN_CANCELLED = "turn_cancelled"
}
