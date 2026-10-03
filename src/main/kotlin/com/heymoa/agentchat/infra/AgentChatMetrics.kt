package com.heymoa.agentchat.infra

import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.common.infra.TestTraffic
import com.heymoa.common.infra.Traffic
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * agent 채팅의 계측입니다. 레지스트리를 [Metrics.globalRegistry]에서 잡는 이유는
 * [com.heymoa.transcription.infra.TranscriptionMetrics]의 주석에 있습니다.
 *
 * 태그는 저카디널리티만 씁니다. `chatId`·`userId`를 태그로 넣으면 활성 시리즈가 사용자 수에 비례해 늡니다.
 */
@Component
class AgentChatMetrics(private val testTraffic: TestTraffic) {
    private val registry = Metrics.globalRegistry

    init {
        // 붙어 있는 연결 수(agentchat.stream.active)는 펌프가 셉니다 — AgentChatStreamPump
        // 첫 실패에서 계열이 태어나면 increase() 가 그 실패를 못 센다. 타이머는 표본 없이 계열을 못 내 카운터를 따로 둔다 (APP-755)
        Traffic.entries.forEach { traffic -> OUTCOMES.forEach { finished(it, traffic).increment(0.0) } }
        Traffic.entries.forEach { traffic ->
            registry.counter(
                "agentchat.send.rejected",
                "reason",
                REJECTED_AI_BUSY,
                "traffic",
                traffic.wire,
            ).increment(0.0)
        }
    }

    /**
     * 턴 하나의 수명 — 턴 행이 선 때부터 정산이 굳힌 때까지. 메트릭 이름은 대시보드가 보고 있어
     * 바꾸지 않습니다.
     */
    fun relayFinished(outcome: String, duration: Duration, traffic: Traffic) {
        registry.timer("agentchat.relay.duration", "outcome", outcome, "traffic", traffic.wire).record(duration)
        finished(outcome, traffic).increment()
    }

    private fun finished(outcome: String, traffic: Traffic) =
        registry.counter("agentchat.relay.finished", "outcome", outcome, "traffic", traffic.wire)

    /** 이 대화의 워크스페이스로 `traffic` 을 정한다. 시험 워크스페이스가 없으면 [workspaceId] 를 안 부른다. */
    fun trafficOf(workspaceId: () -> String?): Traffic = testTraffic.of(workspaceId)

    /** 접수 전에 거절한 보내기·승인 재개. 사유는 저카디널리티 상수만 쓴다. */
    fun sendRejected(reason: String, traffic: Traffic) =
        registry.counter("agentchat.send.rejected", "reason", reason, "traffic", traffic.wire).increment()

    /** 턴 행이 선 때부터 ai 의 첫 프레임까지. 시작 못 한 턴은 재지 못하니 정산의 실패 쪽 수가 분모를 채운다. */
    fun turnStarted(delay: Duration, traffic: Traffic) =
        registry.timer("agentchat.turn.start_delay", "traffic", traffic.wire).record(delay)

    /** 승인이 확정되기까지 사용자가 기다린 시간입니다. 만료가 없으므로 커지는 것은 실패가 아닙니다. */
    fun approvalResolved(decision: ToolApprovalStatus, waited: Duration, traffic: Traffic) =
        registry.timer("agentchat.approval.wait", "decision", decision.name, "traffic", traffic.wire).record(waited)

    companion object {
        /** heymoa-ai 에 자리가 없거나 내려가는 중이라 202 전에 거절했다. */
        const val REJECTED_AI_BUSY = "ai_busy"

        /** 계약상 종료 프레임 `message_end`로 끝났습니다. */
        const val OUTCOME_COMPLETED = "completed"

        /** heymoa-ai가 `error` 로 끝냈거나 `202` 를 못 줬습니다. */
        const val OUTCOME_UPSTREAM_ERROR = "upstream_error"

        /** 사용자가 중지했습니다. 정상 흐름입니다. */
        const val OUTCOME_CANCELLED = "cancelled"

        /** 승인 카드를 내고 멈췄습니다. 실패가 아닙니다 — 나머지 절반은 재개가 나릅니다. */
        const val OUTCOME_WAITING_APPROVAL = "waiting_approval"

        /** heymoa-ai 가 배포·재시작으로 턴을 멈췄다고 알렸습니다. 진짜 장애인 `upstream_error` 와 가릅니다. */
        const val OUTCOME_SERVICE_RESTARTING = "service_restarting"

        /** 워치독 타임아웃 · 거절 · 그 밖의 실패 전부입니다. */
        const val OUTCOME_FAILED = "failed"

        private val OUTCOMES = listOf(
            OUTCOME_COMPLETED,
            OUTCOME_UPSTREAM_ERROR,
            OUTCOME_CANCELLED,
            OUTCOME_WAITING_APPROVAL,
            OUTCOME_FAILED,
            OUTCOME_SERVICE_RESTARTING,
        )
    }
}
