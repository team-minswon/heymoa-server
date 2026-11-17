package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import java.time.Instant

object TurnObservation {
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
