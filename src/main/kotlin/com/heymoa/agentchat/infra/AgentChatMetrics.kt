package com.heymoa.agentchat.infra

import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SUBSCRIPTION_EXECUTOR
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * agent 채팅의 계측입니다. 레지스트리를 [Metrics.globalRegistry]에서 잡는 이유는
 * [com.heymoa.transcription.infra.TranscriptionMetrics]의 주석에 있습니다.
 *
 * **태그는 저카디널리티만 씁니다.** `chatId`·`userId`를 태그로 넣으면 활성 시리즈가 사용자 수에 비례해 늡니다.
 */
@Component
class AgentChatMetrics(@Qualifier(AGENT_CHAT_SUBSCRIPTION_EXECUTOR) subscriptionExecutor: ThreadPoolTaskExecutor) {
    private val registry = Metrics.globalRegistry

    init {
        // 붙어 있는 연결. 여기가 차서 거부되는 것은 503일 뿐 턴은 계속 돕니다.
        Gauge.builder("agentchat.stream.active") { subscriptionExecutor.activeCount.toDouble() }
            .description("붙어 있는 agent 채팅 구독 수")
            .register(registry)
    }

    /**
     * 턴 하나의 수명 — 턴 행이 선 때부터 정산이 굳힌 때까지. 이름은 릴레이 시절 그대로 둡니다.
     * 대시보드가 이 이름을 봅니다.
     */
    fun relayFinished(outcome: String, duration: Duration) = registry.timer(
        "agentchat.relay.duration",
        "outcome",
        outcome,
    ).record(duration)

    /** 승인이 확정되기까지 사용자가 기다린 시간입니다. 만료가 없으므로 커지는 것은 실패가 아닙니다. */
    fun approvalResolved(decision: ToolApprovalStatus, waited: Duration) =
        registry.timer("agentchat.approval.wait", "decision", decision.name).record(waited)

    companion object {
        /** 계약상 종료 프레임 `message_end`로 끝났습니다. */
        const val OUTCOME_COMPLETED = "completed"

        /** heymoa-ai가 `error` 로 끝냈거나 `202` 를 못 줬습니다. */
        const val OUTCOME_UPSTREAM_ERROR = "upstream_error"

        /** 사용자가 중지했습니다. 정상 흐름입니다. */
        const val OUTCOME_CANCELLED = "cancelled"

        /** 승인 카드를 내고 멈췄습니다. 실패가 아닙니다 — 나머지 절반은 재개가 나릅니다. */
        const val OUTCOME_WAITING_APPROVAL = "waiting_approval"

        /** 워치독 타임아웃 · 거절 · 그 밖의 실패 전부입니다. */
        const val OUTCOME_FAILED = "failed"
    }
}
