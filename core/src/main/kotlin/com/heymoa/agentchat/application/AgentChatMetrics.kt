package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.Settler
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.application.Traffic
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class AgentChatMetrics(private val testTraffic: TestTraffic) {
    private val registry = Metrics.globalRegistry

    init {
        // 첫 실패에서 계열이 태어나면 increase() 가 그 실패를 못 셉니다. 0 으로 먼저 등록합니다
        Traffic.entries.forEach { traffic ->
            Settler.entries.forEach { settler ->
                OUTCOME_CODES.forEach { (outcome, code) -> finished(outcome, code, settler, traffic).increment(0.0) }
            }
        }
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

    fun relayFinished(
        outcome: String,
        duration: Duration,
        traffic: Traffic,
        code: TurnFailureCode?,
        settler: Settler,
    ) {
        registry.timer("agentchat.relay.duration", "outcome", outcome, "traffic", traffic.wire).record(duration)
        finished(outcome, code?.name ?: CODE_NONE, settler, traffic).increment()
    }

    private fun finished(outcome: String, code: String, settler: Settler, traffic: Traffic) = registry.counter(
        "agentchat.relay.finished",
        "outcome",
        outcome,
        "code",
        code,
        "settler",
        settler.wire,
        "traffic",
        traffic.wire,
    )

    fun trafficOf(workspaceId: () -> String?): Traffic = testTraffic.of(workspaceId)

    fun sendRejected(reason: String, traffic: Traffic) =
        registry.counter("agentchat.send.rejected", "reason", reason, "traffic", traffic.wire).increment()

    fun turnStarted(delay: Duration, traffic: Traffic) =
        registry.timer("agentchat.turn.start_delay", "traffic", traffic.wire).record(delay)

    fun approvalResolved(decision: ToolApprovalStatus, waited: Duration, traffic: Traffic) =
        registry.timer("agentchat.approval.wait", "decision", decision.name, "traffic", traffic.wire).record(waited)

    companion object {
        const val REJECTED_AI_BUSY = "ai_busy"

        const val OUTCOME_COMPLETED = "completed"

        const val OUTCOME_UPSTREAM_ERROR = "upstream_error"

        const val OUTCOME_CANCELLED = "cancelled"

        const val OUTCOME_WAITING_APPROVAL = "waiting_approval"

        const val OUTCOME_SERVICE_RESTARTING = "service_restarting"

        const val OUTCOME_FAILED = "failed"

        const val CODE_NONE = "none"

        private val OUTCOME_CODES: List<Pair<String, String>> =
            listOf(OUTCOME_COMPLETED, OUTCOME_CANCELLED, OUTCOME_WAITING_APPROVAL).map { it to CODE_NONE } +
                (OUTCOME_UPSTREAM_ERROR to TurnFailureCode.UPSTREAM_ERROR.name) +
                (OUTCOME_SERVICE_RESTARTING to TurnFailureCode.SERVICE_RESTARTING.name) +
                (TurnFailureCode.entries - TurnFailureCode.UPSTREAM_ERROR - TurnFailureCode.SERVICE_RESTARTING)
                    .map { OUTCOME_FAILED to it.name }
    }
}
