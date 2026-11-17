package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventNames
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.TurnFailureCode
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.Instant

object TurnFrames {
    fun startDelayOf(frames: List<StreamFrame>, createdAt: Instant): Duration? =
        frames.firstOrNull()?.let { Duration.between(createdAt, it.at).coerceAtLeast(Duration.ZERO) }

    fun terminalStatusOf(frame: StreamFrame): AgentChatTurnStatus? = when (frame.name) {
        AgentChatEventNames.MESSAGE_END -> AgentChatTurnStatus.COMPLETED
        AgentChatEventNames.ERROR -> AgentChatTurnStatus.FAILED
        AgentChatEventNames.TOOL_APPROVAL_REQUEST -> AgentChatTurnStatus.WAITING_APPROVAL
        else -> null
    }

    fun outcomeOf(tail: AgentChatEvent?, forced: Forced?): TurnOutcome? = when (forced) {
        Forced.Cancelled -> TurnOutcome(AgentChatTurnStatus.CANCELLED)

        is Forced.Failed -> TurnOutcome(AgentChatTurnStatus.FAILED, forced.code)

        null -> when (tail) {
            is AgentChatEvent.MessageEnd ->
                tail.content?.let { TurnOutcome(AgentChatTurnStatus.COMPLETED, content = it, refs = tail.refs) }
                    ?: TurnOutcome(AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR)

            else -> when (val status = tail?.frame?.let(::terminalStatusOf)) {
                null -> null
                AgentChatTurnStatus.FAILED -> TurnOutcome(status, failureCodeOf(tail))
                else -> TurnOutcome(status)
            }
        }
    }

    private fun failureCodeOf(tail: AgentChatEvent): TurnFailureCode =
        if ((tail as? AgentChatEvent.Error)?.code == TurnFailureCode.SERVICE_RESTARTING.name) {
            TurnFailureCode.SERVICE_RESTARTING
        } else {
            TurnFailureCode.UPSTREAM_ERROR
        }

    fun segmentOf(events: List<AgentChatEvent>, status: AgentChatTurnStatus): List<AgentChatEvent> {
        val cards = events.indices.filter { events[it] is AgentChatEvent.ApprovalRequest }
        return if (status == AgentChatTurnStatus.WAITING_APPROVAL) {
            val previous = cards.getOrNull(cards.size - 2) ?: -1
            events.subList(previous + 1, events.size)
        } else {
            events.subList((cards.lastOrNull() ?: -1) + 1, events.size)
        }
    }

    fun planLive(status: AgentChatTurnStatus, frames: List<StreamFrame>): LivePlan = when {
        frames.isEmpty() -> LivePlan.None

        status == AgentChatTurnStatus.WAITING_APPROVAL ->
            LivePlan.CardOnly(frames.lastOrNull { it.name == AgentChatEventNames.TOOL_APPROVAL_REQUEST }?.id)

        else -> LivePlan.Rebuild(frames.last().id)
    }

    fun answerOf(outcome: TurnOutcome, segment: List<AgentChatEvent>): String? = when (outcome.status) {
        AgentChatTurnStatus.COMPLETED -> outcome.content
        AgentChatTurnStatus.CANCELLED, AgentChatTurnStatus.FAILED -> partialAnswerOf(segment)
        else -> null
    }

    fun terminalFrameOf(turnId: String, outcome: TurnOutcome, objectMapper: ObjectMapper): Pair<String, String>? =
        when (outcome.status) {
            AgentChatTurnStatus.FAILED -> {
                val failure = requireNotNull(outcome.code)
                AgentChatEventNames.TURN_FAILED to objectMapper.writeValueAsString(
                    mapOf("turnId" to turnId, "code" to failure.name, "retryable" to failure.retryable),
                )
            }

            AgentChatTurnStatus.CANCELLED ->
                AgentChatEventNames.TURN_CANCELLED to objectMapper.writeValueAsString(mapOf("turnId" to turnId))

            else -> null
        }

    fun partialAnswerOf(segment: List<AgentChatEvent>): String? = segment
        .filterIsInstance<AgentChatEvent.Token>()
        .mapNotNull { it.delta }
        .joinToString("")
        .takeIf { it.isNotBlank() }
}

sealed interface LivePlan {
    data object None : LivePlan

    data class CardOnly(val cursor: String?) : LivePlan

    data class Rebuild(val cursor: String) : LivePlan
}

data class TurnOutcome(
    val status: AgentChatTurnStatus,
    val code: TurnFailureCode? = null,
    val content: String? = null,
    val refs: List<ScopeRef> = emptyList(),
) {
    fun metricLabel(): String = when (status) {
        AgentChatTurnStatus.COMPLETED -> AgentChatMetrics.OUTCOME_COMPLETED

        AgentChatTurnStatus.WAITING_APPROVAL -> AgentChatMetrics.OUTCOME_WAITING_APPROVAL

        AgentChatTurnStatus.CANCELLED -> AgentChatMetrics.OUTCOME_CANCELLED

        AgentChatTurnStatus.FAILED -> when (code) {
            TurnFailureCode.UPSTREAM_ERROR -> AgentChatMetrics.OUTCOME_UPSTREAM_ERROR
            TurnFailureCode.SERVICE_RESTARTING -> AgentChatMetrics.OUTCOME_SERVICE_RESTARTING
            else -> AgentChatMetrics.OUTCOME_FAILED
        }

        AgentChatTurnStatus.IN_PROGRESS -> AgentChatMetrics.OUTCOME_FAILED
    }
}
