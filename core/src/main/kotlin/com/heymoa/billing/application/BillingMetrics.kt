package com.heymoa.billing.application

import com.heymoa.shared.application.afterCommit
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

@Component
class BillingMetrics(private val clock: Clock) {
    private val registry = Metrics.globalRegistry

    init {
        gauge(UNKNOWN_COUNT, "결과 불명(UNKNOWN) 승인 시도 수", "kind", KIND_ATTEMPT) { unknownAttempts.toDouble() }
        gauge(UNKNOWN_COUNT, "결과 불명(UNKNOWN) 환불 수", "kind", KIND_REFUND) { unknownRefunds.toDouble() }
        gauge(UNKNOWN_OLDEST_AGE, "가장 오래된 결과 불명 승인·환불의 첫 전송 뒤 경과(초)") {
            oldestUnknownSince?.let { Duration.between(it, clock.instant()).toMillis() / 1000.0 } ?: 0.0
        }
        gauge(MANUAL_REVIEW_COUNT, "수동 확인 플래그가 선 승인 시도 수", "kind", KIND_ATTEMPT) { reviewAttempts.toDouble() }
        gauge(MANUAL_REVIEW_COUNT, "수동 확인 플래그가 선 환불 수", "kind", KIND_REFUND) { reviewRefunds.toDouble() }
        gauge(MANUAL_REVIEW_COUNT, "빌링키 삭제 수동 확인 수단 수", "kind", KIND_KEY_DELETION) { keyDeletionReviews.toDouble() }
        lastSuccess(WATCH_LAST_SUCCESS, "결제 이상 감시가 끝까지 성공한 마지막 시각(epoch 초)", watchSucceededAt)
        lastSuccess(COLLECTION_LAST_SUCCESS, "거래 수집이 모든 날을 다 읽고 끝난 마지막 시각(epoch 초)", collectionSucceededAt)
        // 첫 사건에서 계열이 태어나면 increase() 가 그 사건을 못 셉니다. 알려진 값마다 0 으로 미리 냅니다
        CHARGE_OUTCOMES.forEach { registry.counter(CHARGE_RESULTS, "outcome", it).increment(0.0) }
        REFUND_OUTCOMES.forEach { registry.counter(REFUND_RESULTS, "outcome", it).increment(0.0) }
        COLLECTION_DAY_OUTCOMES.forEach { registry.counter(COLLECTION_DAY_RESULTS, "outcome", it).increment(0.0) }
        COLLECTION_GAP_OUTCOMES.forEach { registry.counter(COLLECTION_GAP_RESULTS, "outcome", it).increment(0.0) }
        NET_CANCEL_OUTCOMES.forEach { registry.counter(NET_CANCEL_RESULTS, "outcome", it).increment(0.0) }
        RESEND_OUTCOMES.forEach { registry.counter(CHARGE_RESEND_RESULTS, "outcome", it).increment(0.0) }
        TICKS.forEach { tick ->
            TICK_OUTCOMES.forEach { registry.counter(TICK_RUNS, "tick", tick, "outcome", it).increment(0.0) }
        }
    }

    fun charge(outcome: String) = afterCommit { registry.counter(CHARGE_RESULTS, "outcome", outcome).increment() }

    fun refund(outcome: String) = afterCommit { registry.counter(REFUND_RESULTS, "outcome", outcome).increment() }

    fun tick(tick: String, succeeded: Boolean) =
        registry.counter(TICK_RUNS, "tick", tick, "outcome", if (succeeded) "success" else "failure").increment()

    fun collectionDay(outcome: String) = registry.counter(COLLECTION_DAY_RESULTS, "outcome", outcome).increment()

    fun collectionGap(outcome: String) = registry.counter(COLLECTION_GAP_RESULTS, "outcome", outcome).increment()

    fun netCancel(outcome: String) = registry.counter(NET_CANCEL_RESULTS, "outcome", outcome).increment()

    fun chargeResend(outcome: String) = registry.counter(CHARGE_RESEND_RESULTS, "outcome", outcome).increment()

    fun watched(counts: BillingWatchCounts) = BillingMetrics.counts.set(counts)

    fun watchSucceeded(at: Instant) = watchSucceededAt.set(at)

    fun collectionSucceeded(at: Instant) = collectionSucceededAt.set(at)

    private fun lastSuccess(name: String, description: String, at: AtomicReference<Instant?>) {
        registry.find(name).gauge()?.let(registry::remove)
        Gauge.builder(name) {
            at.get()?.epochSecond?.toDouble() ?: Double.NaN
        }.description(description).register(registry)
    }

    private fun gauge(name: String, description: String, vararg tags: String, value: BillingWatchCounts.() -> Double) {
        // 같은 이름의 게이지는 처음 것이 남습니다. 빈이 다시 뜨면 앞 인스턴스의 값을 읽게 되니 갈아 끼웁니다
        registry.find(name).tags(*tags).gauge()?.let(registry::remove)
        Gauge.builder(name) { counts.get().value() }.tags(*tags).description(description).register(registry)
    }

    companion object {
        private val counts = AtomicReference(BillingWatchCounts())
        private val watchSucceededAt = AtomicReference<Instant?>(null)
        private val collectionSucceededAt = AtomicReference<Instant?>(null)

        const val CHARGE_RESULTS = "billing.charge.results"
        const val REFUND_RESULTS = "billing.refund.results"
        const val UNKNOWN_COUNT = "billing.unknown.count"
        const val UNKNOWN_OLDEST_AGE = "billing.unknown.oldest_age_seconds"
        const val MANUAL_REVIEW_COUNT = "billing.manual_review.count"
        const val TICK_RUNS = "billing.tick.runs"
        const val COLLECTION_DAY_RESULTS = "billing.collection.day.results"
        const val COLLECTION_GAP_RESULTS = "billing.collection.gap.results"
        const val NET_CANCEL_RESULTS = "billing.net_cancel.results"
        const val CHARGE_RESEND_RESULTS = "billing.charge.resend.results"
        const val WATCH_LAST_SUCCESS = "billing.watch.last_success_seconds"
        const val COLLECTION_LAST_SUCCESS = "billing.collection.last_success_seconds"

        const val APPROVED = "approved"
        const val DECLINED = "declined"
        const val UNKNOWN = "unknown"
        const val SUCCEEDED = "succeeded"
        const val REJECTED = "rejected"

        const val DAY_COMPLETE = "complete"
        const val DAY_INCOMPLETE = "incomplete"
        const val DAY_EXPIRED = "expired"

        const val GAP_FOUND = "found"
        const val GAP_QUARANTINED = "quarantined"

        const val CANCELED = "canceled"
        const val ALREADY_CANCELED = "already_canceled"
        const val NOT_FOUND = "not_found"
        const val NOT_SENT = "not_sent"

        const val KIND_ATTEMPT = "attempt"
        const val KIND_REFUND = "refund"
        const val KIND_KEY_DELETION = "key_deletion"

        const val TICK_EXECUTE = "execute"
        const val TICK_RECOVER = "recover"
        const val TICK_CHARGE_RECOVER = "charge_recover"
        const val TICK_RENEW = "renew"
        const val TICK_COLLECT = "collect"
        const val TICK_APPLY = "apply"
        const val TICK_WATCH = "watch"

        private val CHARGE_OUTCOMES = listOf(APPROVED, DECLINED, UNKNOWN)
        private val REFUND_OUTCOMES = listOf(SUCCEEDED, REJECTED, UNKNOWN)
        private val TICKS =
            listOf(TICK_EXECUTE, TICK_RECOVER, TICK_CHARGE_RECOVER, TICK_RENEW, TICK_COLLECT, TICK_APPLY, TICK_WATCH)
        private val COLLECTION_DAY_OUTCOMES = listOf(DAY_COMPLETE, DAY_INCOMPLETE, DAY_EXPIRED)
        private val COLLECTION_GAP_OUTCOMES = listOf(GAP_FOUND, GAP_QUARANTINED)
        private val NET_CANCEL_OUTCOMES = listOf(CANCELED, ALREADY_CANCELED, NOT_FOUND, UNKNOWN)
        private val RESEND_OUTCOMES = listOf(APPROVED, DECLINED, NOT_SENT, UNKNOWN)
        private val TICK_OUTCOMES = listOf("success", "failure")
    }
}
