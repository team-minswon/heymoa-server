package com.heymoa.billing.application

import com.heymoa.shared.application.afterCommit
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/**
 * 결제 지표(APP-1575). 레지스트리를 [Metrics.globalRegistry] 에서 잡는 이유는 [com.heymoa.transcription.application.TranscriptionMetrics]
 * 의 주석에 있다. 태그는 결과·종류·tick 이름뿐이다 — 공간·시도 id·금액은 싣지 않는다.
 *
 * 게이지는 결제 이상 감시([WatchBillingHandler])가 센 값을 [watched] 로 갈아 끼운 것을 읽는다. 내보내기 스레드는 DB 를 부르지
 * 않고, 집행 목록도 결제 행도 없으면 감시가 돌지 않으니 0 그대로다.
 *
 * 마지막 성공 시각(epoch 초) 게이지 둘은 감시·거래 수집이 **끝까지 성공했을 때만** 갱신된다. 기동 뒤 한 번도 성공하지 않았으면 NaN 이다 —
 * 결제가 꺼진 환경(감시·수집이 돌지 않음)과 켜진 채 처음부터 실패하는 환경은 tick 실패 카운터(`billing.tick.runs{outcome=failure}`)로 가른다.
 */
@Component
class BillingMetrics(private val clock: Clock) {
    private val registry = Metrics.globalRegistry

    init {
        gauge(UNKNOWN_COUNT, "결과 불명(UNKNOWN) 승인 시도 수", "kind", KIND_ATTEMPT) { unknownAttempts.toDouble() }
        gauge(UNKNOWN_COUNT, "결과 불명(UNKNOWN) 환불 수", "kind", KIND_REFUND) { unknownRefunds.toDouble() }
        gauge(UNKNOWN_OLDEST_AGE, "가장 오래된 결과 불명 승인·환불의 첫 전송 뒤 경과(초)") {
            // 감시가 멈추면 기준 시각이 그대로라 읽는 시각만큼 자란다 — 정체가 그대로 보인다
            oldestUnknownSince?.let { Duration.between(it, clock.instant()).toMillis() / 1000.0 } ?: 0.0
        }
        gauge(MANUAL_REVIEW_COUNT, "수동 확인 플래그가 선 승인 시도 수", "kind", KIND_ATTEMPT) { reviewAttempts.toDouble() }
        gauge(MANUAL_REVIEW_COUNT, "수동 확인 플래그가 선 환불 수", "kind", KIND_REFUND) { reviewRefunds.toDouble() }
        gauge(MANUAL_REVIEW_COUNT, "빌링키 삭제 수동 확인 수단 수", "kind", KIND_KEY_DELETION) { keyDeletionReviews.toDouble() }
        lastSuccess(WATCH_LAST_SUCCESS, "결제 이상 감시가 끝까지 성공한 마지막 시각(epoch 초)", watchSucceededAt)
        lastSuccess(COLLECTION_LAST_SUCCESS, "거래 수집이 모든 날을 다 읽고 끝난 마지막 시각(epoch 초)", collectionSucceededAt)
        // 첫 사건에서 계열이 태어나면 increase() 가 그 사건을 못 센다(APP-755). 알려진 값마다 0 으로 미리 낸다
        CHARGE_OUTCOMES.forEach { registry.counter(CHARGE_RESULTS, "outcome", it).increment(0.0) }
        REFUND_OUTCOMES.forEach { registry.counter(REFUND_RESULTS, "outcome", it).increment(0.0) }
        COLLECTION_DAY_OUTCOMES.forEach { registry.counter(COLLECTION_DAY_RESULTS, "outcome", it).increment(0.0) }
        COLLECTION_GAP_OUTCOMES.forEach { registry.counter(COLLECTION_GAP_RESULTS, "outcome", it).increment(0.0) }
        TICKS.forEach { tick ->
            TICK_OUTCOMES.forEach { registry.counter(TICK_RUNS, "tick", tick, "outcome", it).increment(0.0) }
        }
    }

    /** 승인 결과를 반영한 TX 가 커밋되면 센다. 롤백돼 다시 반영되는 결과를 두 번 세지 않는다. */
    fun charge(outcome: String) = afterCommit { registry.counter(CHARGE_RESULTS, "outcome", outcome).increment() }

    fun refund(outcome: String) = afterCommit { registry.counter(REFUND_RESULTS, "outcome", outcome).increment() }

    /** 건수 0 인 tick 은 로그가 없으니 도는지를 이것으로 본다. */
    fun tick(tick: String, succeeded: Boolean) =
        registry.counter(TICK_RUNS, "tick", tick, "outcome", if (succeeded) "success" else "failure").increment()

    /** 거래 수집이 한 날을 다 읽었는가·덜 읽었는가, 한 번도 다 읽지 못한 날이 읽는 창 밖으로 밀려났는가(APP-1585). */
    fun collectionDay(outcome: String) = registry.counter(COLLECTION_DAY_RESULTS, "outcome", outcome).increment()

    /** 목록에 짝이 없던 우리 승인·환불을 단건 조회로 확인한 결과: 목록 누락([GAP_FOUND])인가 격리([GAP_QUARANTINED])인가(APP-1658). */
    fun collectionGap(outcome: String) = registry.counter(COLLECTION_GAP_RESULTS, "outcome", outcome).increment()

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
        // 같은 이름의 게이지는 처음 것이 남는다. 검사처럼 빈이 다시 뜨면 앞 인스턴스의 값을 읽게 되니 갈아 끼운다
        registry.find(name).tags(*tags).gauge()?.let(registry::remove)
        Gauge.builder(name) { counts.get().value() }.tags(*tags).description(description).register(registry)
    }

    companion object {
        // 레지스트리가 프로세스 전역이라 값도 전역이다. 검사처럼 빈이 여러 벌 뜨면 게이지는 마지막 인스턴스 것만 남는데, 감시는 어느 벌이든 여기 쓴다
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

        const val KIND_ATTEMPT = "attempt"
        const val KIND_REFUND = "refund"
        const val KIND_KEY_DELETION = "key_deletion"

        const val TICK_EXECUTE = "execute"
        const val TICK_RECOVER = "recover"
        const val TICK_RENEW = "renew"
        const val TICK_COLLECT = "collect"
        const val TICK_APPLY = "apply"
        const val TICK_WATCH = "watch"

        private val CHARGE_OUTCOMES = listOf(APPROVED, DECLINED, UNKNOWN)
        private val REFUND_OUTCOMES = listOf(SUCCEEDED, REJECTED, UNKNOWN)
        private val TICKS = listOf(TICK_EXECUTE, TICK_RECOVER, TICK_RENEW, TICK_COLLECT, TICK_APPLY, TICK_WATCH)
        private val COLLECTION_DAY_OUTCOMES = listOf(DAY_COMPLETE, DAY_INCOMPLETE, DAY_EXPIRED)
        private val COLLECTION_GAP_OUTCOMES = listOf(GAP_FOUND, GAP_QUARANTINED)
        private val TICK_OUTCOMES = listOf("success", "failure")
    }
}
