package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventNames
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.AgentChatMetrics
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.Instant

/**
 * 정산이 스트림을 읽는 규칙. 상태가 없는 순수 함수다 — 구간 경계가 틀리면 승인 있는 턴의 행이
 * 두 번 생기는데, 그것을 DB 없이 검사할 수 있어야 한다.
 */
object TurnFrames {
    /** 턴 행이 선 때부터 첫 프레임까지. 프레임이 없으면 시작하지 못한 턴이라 null. */
    fun startDelayOf(frames: List<StreamFrame>, createdAt: Instant): Duration? =
        frames.firstOrNull()?.let { Duration.between(createdAt, it.at).coerceAtLeast(Duration.ZERO) }

    /** 종료 프레임이 정하는 상태. 아직 도는 턴이면 null. */
    fun terminalStatusOf(frame: StreamFrame): AgentChatTurnStatus? = when (frame.name) {
        AgentChatEventNames.MESSAGE_END -> AgentChatTurnStatus.COMPLETED
        AgentChatEventNames.ERROR -> AgentChatTurnStatus.FAILED
        AgentChatEventNames.TOOL_APPROVAL_REQUEST -> AgentChatTurnStatus.WAITING_APPROVAL
        else -> null
    }

    /**
     * 이번 정산이 굳힐 상태. 스트림 꼬리가 정하고, [forced] 가 있으면 그것이 이긴다. 아직 도는 턴이면 null.
     *
     * 완료인데 답이 비었으면 실패로 접는다 — 답 없는 완료가 남으면 화면이 그릴 것이 없다.
     */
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

    /** ai 의 `error.code` 는 입력이다. server 가 아는 하나(배포 중단)만 옮기고 나머지는 `UPSTREAM_ERROR`. */
    private fun failureCodeOf(tail: AgentChatEvent): TurnFailureCode =
        if ((tail as? AgentChatEvent.Error)?.code == TurnFailureCode.SERVICE_RESTARTING.name) {
            TurnFailureCode.SERVICE_RESTARTING
        } else {
            TurnFailureCode.UPSTREAM_ERROR
        }

    /**
     * 이번 정산이 행을 만드는 구간. 승인 카드가 경계다.
     *
     * - `WAITING_APPROVAL`(꼬리가 카드): 직전 카드 다음부터 이번 카드까지
     * - 그 밖: 마지막 카드 다음부터 끝까지. 카드가 없으면 처음부터
     */
    fun segmentOf(events: List<AgentChatEvent>, status: AgentChatTurnStatus): List<AgentChatEvent> {
        val cards = events.indices.filter { events[it] is AgentChatEvent.ApprovalRequest }
        return if (status == AgentChatTurnStatus.WAITING_APPROVAL) {
            val previous = cards.getOrNull(cards.size - 2) ?: -1
            events.subList(previous + 1, events.size)
        } else {
            events.subList((cards.lastOrNull() ?: -1) + 1, events.size)
        }
    }

    /** 도는 턴을 새로고침할 때의 계획. 승인 카드까지의 행은 정산이 이미 넣었으므로 카드 대기는 다시 만들지 않는다. */
    fun planLive(status: AgentChatTurnStatus, frames: List<StreamFrame>): LivePlan = when {
        frames.isEmpty() -> LivePlan.None

        status == AgentChatTurnStatus.WAITING_APPROVAL ->
            LivePlan.CardOnly(frames.lastOrNull { it.name == AgentChatEventNames.TOOL_APPROVAL_REQUEST }?.id)

        else -> LivePlan.Rebuild(frames.last().id)
    }

    /** 정산이 쓸 답. 완료는 본문, 취소·실패는 쌓인 토큰, 그 밖은 없다. */
    fun answerOf(outcome: TurnOutcome, segment: List<AgentChatEvent>): String? = when (outcome.status) {
        AgentChatTurnStatus.COMPLETED -> outcome.content
        AgentChatTurnStatus.CANCELLED, AgentChatTurnStatus.FAILED -> partialAnswerOf(segment)
        else -> null
    }

    /** 리더에게 보낼 종료 프레임 (이름, 본문). 스트림이 이미 닫힌 완료·승인 대기는 null. */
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

    /** 구간 안 `token` 델타를 이어 붙인 것. 공백만이면 null — 행을 만들지 않는다. */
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

/** 정산이 굳힐 것. [content]·[refs] 는 완료일 때만 있다. */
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
