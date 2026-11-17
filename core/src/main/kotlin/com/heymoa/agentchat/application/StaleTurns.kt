package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEventNames
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import java.time.Instant

object StaleTurns {
    private val SERVER_TERMINAL_EVENTS = setOf(AgentChatEventNames.TURN_FAILED, AgentChatEventNames.TURN_CANCELLED)

    fun isUnreadTimeout(
        status: AgentChatTurnStatus,
        lastSeenBefore: Instant?,
        updatedAt: Instant,
        threshold: Instant,
    ): Boolean = status == AgentChatTurnStatus.IN_PROGRESS &&
        maxOf(lastSeenBefore ?: Instant.MIN, updatedAt).isBefore(threshold)

    fun settlesFirst(status: AgentChatTurnStatus, tail: StreamFrame?): Boolean {
        val terminal = tail?.let(TurnFrames::terminalStatusOf)
        return terminal != null && terminal != status
    }

    data class Staleness(val lastSeen: Instant?, val stale: Boolean)

    fun stalenessOf(
        status: AgentChatTurnStatus,
        tail: StreamFrame?,
        updatedAt: Instant,
        threshold: Instant,
    ): Staleness {
        if (status != AgentChatTurnStatus.IN_PROGRESS) return Staleness(null, false)
        if (tail != null && tail.name in SERVER_TERMINAL_EVENTS) return Staleness(null, false)
        val lastSeen = maxOf(tail?.at ?: Instant.MIN, updatedAt)
        return Staleness(lastSeen, lastSeen.isBefore(threshold))
    }
}
