package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * 결제 이상 감시(APP-1575). 복구 tick 끝에서 [BillingWatchCounts] 를 세어 하나라도 0 이 아니면 ERROR 한 줄을 남긴다 — 저장소의 알림 규칙
 * (`heymoa error logs`)이 ERROR 만 보므로 지표·새 채널 없이 사람에게 닿는다. 같은 건수는 인스턴스마다 `billing.watch.repeat-every` 에 한 번만,
 * 건수가 바뀌면 바로 다시 남긴다. 모두 0 이 되면 기억을 지워 다시 생기면 바로 알린다.
 */
@Component
class WatchBillingHandler(
    private val repository: BillingWatchRepository,
    private val properties: BillingProperties,
    private val metrics: BillingMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var last: Pair<BillingWatchCounts, Instant>? = null

    /** ERROR 를 남겼으면 true. */
    fun watch(now: Instant): Boolean {
        val watch = properties.watch
        val watched = repository.count(
            now,
            now - watch.staleAfter,
            now - watch.policyEndedWithin,
            properties.plan.policyVersion,
        )
        metrics.watched(watched)
        val counts = watched.alarm
        if (counts.clear) {
            last = null
            return false
        }
        val previous = last
        if (previous != null && previous.first == counts && now < previous.second + watch.repeatEvery) return false
        last = counts to now
        // 알림 규칙이 이 문구로 묶는다(harness/rules/logging.md 「운영 대시보드·알림이 의존하는 로그」). 건수만 싣는다
        log.error(
            "결제 이상 감지: stalledAttemptCount={}, stalledRefundCount={}, stalledSetupCount={}, " +
                "reviewAttemptCount={}, reviewRefundCount={}, unrecoverableSetupCount={}, " +
                "quarantinedTransactionCount={}, keyDeletionReviewCount={}, unboundApprovalCount={}, " +
                "paidCycleWithoutApprovalCount={}, " +
                "activeWithoutGrantCount={}, refundedWithActiveGrantCount={}, policyEndedCount={}",
            counts.stalledAttempts,
            counts.stalledRefunds,
            counts.stalledSetups,
            counts.reviewAttempts,
            counts.reviewRefunds,
            counts.unrecoverableSetups,
            counts.quarantinedTransactions,
            counts.keyDeletionReviews,
            counts.unboundApprovals,
            counts.paidCyclesWithoutApproval,
            counts.activeWithoutGrant,
            counts.refundedWithActiveGrant,
            counts.policyEndedSubscriptions,
        )
        return true
    }
}
