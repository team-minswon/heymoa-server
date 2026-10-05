package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import java.time.Instant

/**
 * 정산이 읽은 이벤트에서 턴 지연 지표의 시각을 뽑는다. 상태가 없는 순수 함수다.
 *
 * 내용 프레임은 공백이 아닌 `token` 과 `tool_call_result` 다. `thinking_delta` 는 고정 진행 줄이 쓰는
 * 이름이라 내용이 아니다 — 문구를 몰라도 이름만으로 거른다.
 */
object TurnObservation {
    /** [approvalSeen] 이 true 면 사람의 승인 대기가 시각에 섞이므로 지표에서 뺀다. */
    data class Timings(
        val firstContent: Instant?,
        val firstBody: Instant?,
        val lastContent: Instant?,
        val approvalSeen: Boolean,
    )

    fun of(events: List<AgentChatEvent>): Timings {
        var firstContent: Instant? = null
        var firstBody: Instant? = null
        var lastContent: Instant? = null
        var approvalSeen = false
        for (event in events) {
            val isBody = event is AgentChatEvent.Token && !event.delta.isNullOrBlank()
            if (isBody || event is AgentChatEvent.CallResult) {
                firstContent = firstContent ?: event.at
                lastContent = event.at
            }
            if (isBody) firstBody = firstBody ?: event.at
            if (event is AgentChatEvent.ApprovalRequest) approvalSeen = true
        }
        return Timings(firstContent, firstBody, lastContent, approvalSeen)
    }
}
