package com.heymoa.billing.domain

import java.time.Instant

enum class BillingReviewKind { ATTEMPT, REFUND, REMOTE_TRANSACTION, KEY_DELETION }

enum class BillingOperatorActionKind {
    ATTEMPT_APPROVED,
    ATTEMPT_NOT_APPROVED,
    REFUND_COMPLETED,
    REFUND_NOT_COMPLETED,
    ACKNOWLEDGE,
    REQUEST_REFUND,
}

data class BillingOperatorAction(
    val operatorUserId: String,
    val action: BillingOperatorActionKind,
    val targetKind: BillingReviewKind,
    val targetId: String,
    val workspaceId: String?,
    val subscriptionId: String?,
    val reason: String,
    val pgTransactionKey: String?,
    val requestKey: String,
    val id: String? = null,
    val createdAt: Instant? = null,
) {
    fun sameRequestAs(other: BillingOperatorAction): Boolean = action == other.action &&
        targetKind == other.targetKind &&
        targetId == other.targetId &&
        reason == other.reason &&
        pgTransactionKey == other.pgTransactionKey

    companion object {
        const val MAX_REASON_LENGTH = 500
    }
}
