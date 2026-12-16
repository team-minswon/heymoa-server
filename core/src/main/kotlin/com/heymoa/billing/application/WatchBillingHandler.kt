package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class WatchBillingHandler(
    private val repository: BillingWatchRepository,
    private val properties: BillingProperties,
    private val metrics: BillingMetrics,
    private val memory: BillingAlarmMemoryPort,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun watch(now: Instant): Boolean {
        repository.flagOverdueCharges(now - properties.unknownAlertAfter, now).forEach {
            log.warn(
                "결제 승인 결과 불명: workspaceId={}, attemptId={}, orderId={}, manualReview=true, reason={}",
                it.workspaceId,
                it.attemptId,
                it.orderId,
                it.errorCode,
            )
        }
        val alarmed = alarm(now)
        metrics.watchSucceeded(now)
        return alarmed
    }

    private fun alarm(now: Instant): Boolean {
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
            memory.forget()
            return false
        }
        if (!memory.rememberIfDue(counts, watch.repeatEvery)) return false
        log.error(
            "결제 이상 감지: stalledAttemptCount={}, stalledRefundCount={}, stalledSetupCount={}, " +
                "stalledRemoteTransactionCount={}, " +
                "reviewAttemptCount={}, reviewRefundCount={}, " +
                "quarantinedTransactionCount={}, keyDeletionReviewCount={}, unboundApprovalCount={}, " +
                "paidCycleWithoutApprovalCount={}, " +
                "activeWithoutGrantCount={}, refundedWithActiveGrantCount={}, policyEndedCount={}",
            counts.stalledAttempts,
            counts.stalledRefunds,
            counts.stalledSetups,
            counts.stalledRemoteTransactions,
            counts.reviewAttempts,
            counts.reviewRefunds,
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
