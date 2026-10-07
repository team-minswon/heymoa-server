package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.TurnObservation
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.shared.application.Traffic
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.Timer
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 채팅 턴 관측 지표(APP-879). 태그는 저카디널리티만 쓴다.
 *
 * 새 시리즈는 전부 생성자에서 0 으로 먼저 등록한다. 첫 사건에서 계열이 태어나면 `increase()` 가
 * 그 첫 사건을 못 센다(APP-755).
 */
@Component
class AgentChatTurnMetrics(private val clock: Clock) {
    private val registry = Metrics.globalRegistry

    private val active = mapOf(
        IN_PROGRESS to AtomicInteger(),
        WAITING_APPROVAL to AtomicInteger(),
    )

    /** 마지막으로 워치독 틱이 끝난 시각(epoch 초). 기동 시각에서 시작해 0 이 되지 않는다. */
    private val lastTick = AtomicLong(clock.instant().epochSecond)

    val lastTickEpochSeconds: Long get() = lastTick.get()

    fun activeTurns(status: String): Int = active.getValue(status).get()

    init {
        Traffic.entries.forEach { traffic ->
            OUTCOMES.forEach { outcome ->
                KINDS.forEach {
                    timer(it, outcome, traffic)
                    missed(it, outcome, traffic)
                }
            }
        }
        REASONS.forEach { timedOut(it) }
        CURSORS.forEach { attached(it) }
        active.forEach { (status, value) ->
            Gauge.builder("agentchat.turn.active", value) { it.get().toDouble() }
                .description("실행 중인 agent 채팅 턴 수. 인스턴스마다 같은 DB 를 봐서 값이 같다 — max() 로 읽는다")
                .tag("status", status)
                .register(registry)
        }
        Gauge.builder("agentchat.watchdog.last_tick_seconds", lastTick) { it.get().toDouble() }
            .description("워치독 틱이 마지막으로 끝난 시각(epoch 초)")
            .register(registry)
    }

    /**
     * 정산이 굳힌 턴의 첫 내용·첫 본문·종결 공백. 못 잰 것은 [missed] 로 센다.
     * 승인 대기 정산과 승인 카드가 있었던 턴은 사람 대기가 섞여 재지 않는다.
     */
    fun contentObserved(
        outcome: String,
        status: AgentChatTurnStatus,
        traffic: Traffic,
        createdAt: Instant,
        timings: TurnObservation.Timings,
        terminalAt: Instant,
    ) {
        if (status == AgentChatTurnStatus.WAITING_APPROVAL || timings.approvalSeen) return
        record(KIND_FIRST_CONTENT, outcome, traffic, timings.firstContent?.let { Duration.between(createdAt, it) })
        record(KIND_FIRST_BODY, outcome, traffic, timings.firstBody?.let { Duration.between(createdAt, it) })
        record(KIND_TERMINAL_GAP, outcome, traffic, timings.lastContent?.let { Duration.between(it, terminalAt) })
    }

    private fun record(kind: String, outcome: String, traffic: Traffic, elapsed: Duration?) {
        if (elapsed == null) {
            missed(kind, outcome, traffic).increment()
        } else {
            timer(kind, outcome, traffic).record(elapsed.coerceAtLeast(Duration.ZERO))
        }
    }

    /** 워치독 틱이 한 바퀴 끝났다. 목록을 못 읽어 틱이 던지면 부르지 않는다. */
    fun watchdogTicked(inProgress: Int, waitingApproval: Int) {
        active.getValue(IN_PROGRESS).set(inProgress)
        active.getValue(WAITING_APPROVAL).set(waitingApproval)
        lastTick.set(clock.instant().epochSecond)
    }

    /** `TURN_TIMEOUT` 으로 실제 굳힌 건 하나. */
    fun watchdogTimedOut(reason: String) = timedOut(reason).increment()

    /** SSE 구독 하나가 붙었다. [cursor] 는 [CURSORS] 중 하나. */
    fun streamAttached(cursor: String) = attached(cursor).increment()

    private fun timer(kind: String, outcome: String, traffic: Traffic): Timer = Timer.builder("agentchat.turn.$kind")
        .tag("outcome", outcome)
        .tag("traffic", traffic.wire)
        .serviceLevelObjectives(*BUCKETS)
        .register(registry)

    private fun missed(kind: String, outcome: String, traffic: Traffic): Counter =
        registry.counter("agentchat.turn.content_missed", "kind", kind, "outcome", outcome, "traffic", traffic.wire)

    private fun timedOut(reason: String): Counter = registry.counter("agentchat.watchdog.timed_out", "reason", reason)

    private fun attached(cursor: String): Counter = registry.counter("agentchat.stream.attach", "cursor", cursor)

    companion object {
        const val IN_PROGRESS = "in_progress"
        const val WAITING_APPROVAL = "waiting_approval"

        const val KIND_FIRST_CONTENT = "first_content"
        const val KIND_FIRST_BODY = "first_body"
        const val KIND_TERMINAL_GAP = "terminal_gap"

        const val REASON_NO_PROGRESS = "no_progress"
        const val REASON_NO_HEARTBEAT = "no_heartbeat"
        const val REASON_STREAM_UNREAD = "stream_unread"

        const val CURSOR_NONE = "none"
        const val CURSOR_AFTER = "after"
        const val CURSOR_LAST_EVENT_ID = "last_event_id"

        private val KINDS = listOf(KIND_FIRST_CONTENT, KIND_FIRST_BODY, KIND_TERMINAL_GAP)

        private val REASONS = listOf(REASON_NO_PROGRESS, REASON_STREAM_UNREAD, REASON_NO_HEARTBEAT)
        private val CURSORS = listOf(CURSOR_NONE, CURSOR_AFTER, CURSOR_LAST_EVENT_ID)

        private val OUTCOMES = listOf(
            AgentChatMetrics.OUTCOME_COMPLETED,
            AgentChatMetrics.OUTCOME_UPSTREAM_ERROR,
            AgentChatMetrics.OUTCOME_CANCELLED,
            AgentChatMetrics.OUTCOME_FAILED,
            AgentChatMetrics.OUTCOME_SERVICE_RESTARTING,
        )

        /**
         * 초. 목표 값을 아직 정하지 않아 서버에서 백분위를 안 내고 Prometheus 가 `histogram_quantile` 로 읽는다.
         * 상한 300 은 ai 턴 상한(280초)을 덮는다.
         */
        private val BUCKETS = listOf(1L, 2L, 5L, 10L, 20L, 30L, 60L, 120L, 300L)
            .map { Duration.ofSeconds(it) }
            .toTypedArray()
    }
}
