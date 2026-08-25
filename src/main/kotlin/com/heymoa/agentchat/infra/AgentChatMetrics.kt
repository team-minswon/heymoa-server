package com.heymoa.agentchat.infra

import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SUBSCRIPTION_EXECUTOR
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_TURN_EXECUTOR
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * agent 채팅 중계의 계측입니다.
 *
 * 레지스트리를 [Metrics.globalRegistry]에서 잡는 이유는
 * [com.heymoa.transcription.infra.TranscriptionMetrics]의 주석에 있습니다. 여기서 다시 적지
 * 않습니다 — 같은 사실이 두 곳에 있으면 한쪽만 낡습니다.
 *
 * **태그는 저카디널리티만 씁니다.** `chatId`·`userId`를 태그로 넣으면 활성 시리즈가 사용자
 * 수에 비례해 늘어 무료 티어 상한(10k)을 태웁니다. 식별자는 로그에만 남깁니다.
 */
@Component
class AgentChatMetrics(
    @Qualifier(AGENT_CHAT_TURN_EXECUTOR) turnExecutor: ThreadPoolTaskExecutor,
    @Qualifier(AGENT_CHAT_SUBSCRIPTION_EXECUTOR) subscriptionExecutor: ThreadPoolTaskExecutor,
) {
    private val registry = Metrics.globalRegistry

    init {
        // **되짚을 신호가 이 값입니다.** 32는 heymoa-ai의 처리 용량에 묶여 서버만 못 올리는
        // 값이라, 올릴지 말지를 정하려면 "실제로 32에 얼마나 붙나"를 먼저 봐야 합니다.
        // 거부가 처음 나기 전에는 여유가 많은지 한 칸 남았는지 구분할 방법이 없습니다.
        Gauge.builder("agentchat.turn.active") { turnExecutor.activeCount.toDouble() }
            .description("동시에 도는 agent 채팅 턴 수")
            .register(registry)

        // 붙어 있는 연결. 턴과 **다른 것을 셉니다** — 한 턴에 탭이 여럿 붙을 수 있고,
        // 여기가 차서 거부되는 것은 503일 뿐 턴은 계속 돕니다.
        Gauge.builder("agentchat.stream.active") { subscriptionExecutor.activeCount.toDouble() }
            .description("붙어 있는 agent 채팅 구독 수")
            .register(registry)
    }

    /**
     * 중계 하나의 수명입니다.
     *
     * `OutboundHttpLoggingInterceptor`가 재는 것은 응답 헤더까지라(스스로 `headerElapsedMs`라고
     * 이름 붙였습니다) 스트림 전체를 덮지 못합니다. 그 공백이 이 타이머입니다.
     *
     * **`scope` 태그가 없습니다.** 대화가 회의록에 매이지 않게 되면서 중계 하나를 가를 축이
     * 아니게 됐습니다 — 턴마다 붙는 회의록 수는 지표가 아니라 로그가 답니다.
     */
    fun relayFinished(outcome: String, duration: Duration) = registry.timer(
        "agentchat.relay.duration",
        "outcome",
        outcome,
    ).record(duration)

    /**
     * 이벤트 버퍼가 프레임을 버렸습니다. **버리는 것 자체는 의도한 동작입니다** — 붙어만 있고
     * 안 읽는 연결이 힙을 무한히 먹는 쪽이 더 나쁩니다. 다만 이 값이 평시에 움직이면
     * 「재접속이 닿는 거리」로 잡은 상한이 실제 흐름을 못 덮는다는 뜻이라, 상한을 재는 유일한
     * 신호가 여기입니다.
     */
    fun bufferEvicted(reason: String) = registry.counter("agentchat.buffer.evicted", "reason", reason).increment()

    /**
     * 승인이 확정되기까지 사용자가 기다린 시간입니다. 계약 상한(300초, [ToolApprovalStatus]를
     * 쓰는 `ToolApproval.WAIT_TIMEOUT`)에 가까워지면 만료가 늘기 시작하므로, 만료 건수보다
     * 이쪽이 먼저 움직입니다.
     */
    fun approvalResolved(decision: ToolApprovalStatus, waited: Duration) =
        registry.timer("agentchat.approval.wait", "decision", decision.name).record(waited)

    /**
     * 확정되지 못하고 만료된 승인입니다. 스트림 종료 정리와 watchdog 두 경로가 있고, 둘은
     * 원인이 다릅니다 — 전자는 그 스트림이 끝난 것이고 후자는 프로세스가 죽어 정리를 못 한
     * 잔여물입니다. 태그로 갈라야 "배포 때마다 만료가 튄다" 같은 것이 보입니다.
     */
    fun approvalExpired(source: String, count: Int) {
        if (count > 0) registry.counter("agentchat.approval.expired", "source", source).increment(count.toDouble())
    }

    companion object {
        /** 계약상 종료 이벤트 `message_end`로 끝났습니다. */
        const val OUTCOME_COMPLETED = "completed"

        /** heymoa-ai가 `error` 이벤트로 끝냈습니다. 중계 자체는 정상 동작했습니다. */
        const val OUTCOME_UPSTREAM_ERROR = "upstream_error"

        /** 클라이언트가 연결을 끊어 중계가 스스로 멈췄습니다. 정상 흐름입니다. */
        const val OUTCOME_CANCELLED = "cancelled"

        /** 예외로 중단됐습니다. 위 셋 중 어느 것도 아닌 나머지 전부입니다. */
        const val OUTCOME_FAILED = "failed"

        /** 스트림 종료 시 그 스트림이 등록한 잔존 PENDING 정리. */
        const val EXPIRY_SOURCE_STREAM = "stream"

        /** 주기 watchdog. 프로세스가 죽어 위 정리가 실행되지 못한 건을 치웁니다. */
        const val EXPIRY_SOURCE_WATCHDOG = "watchdog"

        /** 링이 상한을 넘어 앞자리를 버렸습니다. */
        const val EVICT_REASON_OVERFLOW = "overflow"

        /** 구독자가 못 따라가 그 연결의 큐가 넘쳤습니다. */
        const val EVICT_REASON_LAG = "lag"
    }
}
