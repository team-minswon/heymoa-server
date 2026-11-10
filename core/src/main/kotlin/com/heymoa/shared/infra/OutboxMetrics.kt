package com.heymoa.shared.infra

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/**
 * 아웃박스 발행의 계측 (APP-875). 레지스트리를 [Metrics.globalRegistry] 에서 잡는 이유는
 * [com.heymoa.transcription.application.TranscriptionMetrics] 의 주석에 있다.
 *
 * `event_type` 은 디스패처가 선언한 값뿐이라 저카디널리티다.
 */
@Component
class OutboxMetrics(private val clock: Clock) {
    private val registry = Metrics.globalRegistry

    /** 주기마다 [oldestPending] 이 갈아 끼운다. 내보내기 스레드가 DB 를 안 부르게 값만 둔다. */
    private val oldestOverdueSince = AtomicReference<Instant?>(null)
    private val failedRows = AtomicReference<Map<String, Long>>(emptyMap())

    init {
        // 같은 이름의 게이지는 처음 것이 남는다. 검사처럼 빈이 다시 뜨면 앞 인스턴스의 값을 읽게 되니 갈아 끼운다
        registry.find(PENDING_OLDEST_AGE).gauge()?.let(registry::remove)
        // poller 가 멈추면 기준값이 그대로라 읽는 시각만큼 나이가 자란다 -- 정체가 그대로 보인다
        Gauge.builder(PENDING_OLDEST_AGE) {
            oldestOverdueSince.get()?.let { Duration.between(it, clock.instant()).toMillis() / 1000.0 } ?: 0.0
        }.description("나갈 시각이 지났는데 아직 안 나간 아웃박스 행 중 가장 오래 밀린 것의 나이(초)").register(registry)
    }

    /**
     * 첫 사건에서 계열이 태어나면 `increase()` 가 그 사건을 못 센다. 알려진 종류마다 0 으로 미리 낸다 (APP-755).
     * 타이머는 표본 없이 계열을 못 내므로 실패의 수는 카운터가 정본이다.
     */
    fun prime(eventTypes: Collection<String>) {
        val knownTypes = eventTypes.toSet()
        knownTypes.forEach { type ->
            FAILURE_REASONS.forEach { failed(type, it).increment(0.0) }
            republished(type).increment(0.0)
        }
        (knownTypes + UNKNOWN_EVENT_TYPE).forEach { type ->
            registry.find(FAILED_ROWS).tag("event_type", type).gauge()?.let(registry::remove)
            Gauge.builder(FAILED_ROWS) {
                val counts = failedRows.get()
                if (type == UNKNOWN_EVENT_TYPE) {
                    counts.filterKeys { it !in knownTypes }.values.sum().toDouble()
                } else {
                    (counts[type] ?: 0L).toDouble()
                }
            }.tag("event_type", type).description("현재 FAILED 상태로 격리된 아웃박스 행 수").register(registry)
        }
    }

    fun published(eventType: String, elapsed: Duration, retried: Boolean) {
        timer(eventType, OUTCOME_PUBLISHED).record(elapsed)
        if (retried) republished(eventType).increment()
    }

    fun failed(eventType: String, elapsed: Duration, timedOut: Boolean) {
        val reason = if (timedOut) REASON_TIMEOUT else REASON_ERROR
        timer(eventType, reason.outcome()).record(elapsed)
        failed(eventType, reason).increment()
    }

    /** [since] 는 가장 오래 밀린 행이 밀리기 시작한 시각이다. 일부러 미뤄 둔 행은 들어오지 않는다(`OutboxEventRepository.findOldestOverdueSince`). */
    fun oldestPending(since: Instant?) = oldestOverdueSince.set(since)

    fun failedRows(counts: Map<String, Long>) = failedRows.set(counts.toMap())

    private fun timer(eventType: String, outcome: String) =
        registry.timer(SEND_DURATION, "event_type", eventType, "outcome", outcome)

    private fun failed(eventType: String, reason: String) =
        registry.counter(SEND_FAILED, "event_type", eventType, "reason", reason)

    private fun republished(eventType: String) = registry.counter(REPUBLISHED, "event_type", eventType)

    private fun String.outcome() = if (this == REASON_TIMEOUT) OUTCOME_TIMEOUT else OUTCOME_FAILED

    companion object {
        const val SEND_DURATION = "outbox.send.duration"
        const val SEND_FAILED = "outbox.send.failed"

        /** 앞선 시도가 실패로 남은 행을 이번에 보냈다. 앞선 시도가 시한 초과였다면 실제로는 두 번 나갔을 수 있다. */
        const val REPUBLISHED = "outbox.republished"
        const val PENDING_OLDEST_AGE = "outbox.pending.oldest_age_seconds"
        const val FAILED_ROWS = "outbox.failed.rows"
        const val UNKNOWN_EVENT_TYPE = "unknown"

        const val OUTCOME_PUBLISHED = "published"
        const val OUTCOME_FAILED = "failed"
        const val OUTCOME_TIMEOUT = "timeout"

        const val REASON_TIMEOUT = "timeout"
        const val REASON_ERROR = "error"
        private val FAILURE_REASONS = listOf(REASON_TIMEOUT, REASON_ERROR)
    }
}
