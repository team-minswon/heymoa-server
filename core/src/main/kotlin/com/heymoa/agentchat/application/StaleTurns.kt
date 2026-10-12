package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEventNames
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import java.time.Instant

/** 워치독이 턴을 굳힐지 가르는 순수 판정. 쓰기와 정산 호출은 [FailStaleAgentChatTurnsService] 에 남는다. */
object StaleTurns {
    private val SERVER_TERMINAL_EVENTS = setOf(AgentChatEventNames.TURN_FAILED, AgentChatEventNames.TURN_CANCELLED)

    /** 꼬리를 못 읽는 tick 의 타임아웃. 마지막으로 본 때가 없으면 `updated_at` 만 쓴다. */
    fun isUnreadTimeout(
        status: AgentChatTurnStatus,
        lastSeenBefore: Instant?,
        updatedAt: Instant,
        threshold: Instant,
    ): Boolean = status == AgentChatTurnStatus.IN_PROGRESS &&
        maxOf(lastSeenBefore ?: Instant.MIN, updatedAt).isBefore(threshold)

    /**
     * 꼬리가 정하는 상태가 지금과 다르면 타임아웃보다 정산이 먼저다. 정산이 못 하면 타임아웃 판정으로 내려간다.
     *
     * 승인 카드가 꼬리인데 `updated_at` 이 카드보다 뒤면 재개가 다시 연 턴이다 — ai 가 첫 프레임을 쓰기 전의 틈이라
     * 굳힐 것이 없다. 첫 정산을 기다리는 턴은 카드가 디스패치 직후 하트비트 기록보다 늦게 오므로 여기 걸리지 않는다.
     */
    fun settlesFirst(status: AgentChatTurnStatus, tail: StreamFrame?, updatedAt: Instant): Boolean {
        val terminal = tail?.let(TurnFrames::terminalStatusOf) ?: return false
        if (terminal == AgentChatTurnStatus.WAITING_APPROVAL && updatedAt.isAfter(tail.at)) return false
        return terminal != status
    }

    /** [lastSeen] 이 null 이면 이번 tick 에 잰 것이 없다(기록도 안 한다). */
    data class Staleness(val lastSeen: Instant?, val stale: Boolean)

    /**
     * 꼬리를 읽었을 때. 승인 직후는 ai 가 첫 프레임을 쓰기 전이라 꼬리가 옛 카드이고 재개가 `updated_at` 을
     * 찍으므로 둘 중 최근 것을 본다. `turn_failed` · `turn_cancelled` 가 꼬리면 이미 굳은 턴이 아직
     * IN_PROGRESS 로 보이는 틈이라 건너뛴다.
     */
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
