package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingReviewKind
import java.time.Instant

data class BillingWatchCounts(
    val stalledAttempts: Long = 0,
    val stalledRefunds: Long = 0,
    val stalledSetups: Long = 0,
    val stalledRemoteTransactions: Long = 0,
    val reviewAttempts: Long = 0,
    val reviewRefunds: Long = 0,
    val quarantinedTransactions: Long = 0,
    val keyDeletionReviews: Long = 0,
    val unboundApprovals: Long = 0,
    val paidCyclesWithoutApproval: Long = 0,
    val activeWithoutGrant: Long = 0,
    val refundedWithActiveGrant: Long = 0,
    val policyEndedSubscriptions: Long = 0,
    val unknownAttempts: Long = 0,
    val unknownRefunds: Long = 0,
    val oldestUnknownSince: Instant? = null,
) {
    val alarm: BillingWatchCounts get() = copy(unknownAttempts = 0, unknownRefunds = 0, oldestUnknownSince = null)

    val clear: Boolean get() = alarm == BillingWatchCounts()
}

data class BillingReview(
    val kind: BillingReviewKind,
    val id: String,
    val workspaceId: String?,
    val subscriptionId: String?,
    val orderId: String?,
    val amountKrw: Long?,
    val status: String,
    val reason: String?,
    val createdAt: Instant,
)

data class OverdueCharge(val attemptId: String, val workspaceId: String?, val orderId: String, val errorCode: String?)

interface BillingWatchRepository {
    fun flagOverdueCharges(dispatchedBefore: Instant, now: Instant): List<OverdueCharge>

    fun count(now: Instant, staleBefore: Instant, policyEndedSince: Instant, policyVersion: String): BillingWatchCounts

    fun findReviews(): List<BillingReview>

    fun findReview(kind: BillingReviewKind, id: String): BillingReview?
}

interface BillingOperatorActionRepository {
    fun findByRequestKey(operatorUserId: String, requestKey: String): BillingOperatorAction?

    fun save(action: BillingOperatorAction): BillingOperatorAction
}
