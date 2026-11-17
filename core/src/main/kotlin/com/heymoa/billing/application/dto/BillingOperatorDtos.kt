package com.heymoa.billing.application.dto

import com.heymoa.billing.domain.BillingReviewKind

enum class ChargeResolution { APPROVED, NOT_APPROVED }

enum class RefundResolution { COMPLETED, NOT_COMPLETED }

data class ResolveChargeAttemptCommand(
    val operatorUserId: String,
    val attemptId: String,
    val outcome: ChargeResolution,
    val pgTransactionKey: String?,
    val reason: String,
    val requestKey: String,
)

data class ResolveRefundCommand(
    val operatorUserId: String,
    val refundId: String,
    val outcome: RefundResolution,
    val pgTransactionKey: String?,
    val reason: String,
    val requestKey: String,
)

data class AcknowledgeBillingReviewCommand(
    val operatorUserId: String,
    val kind: BillingReviewKind,
    val targetId: String,
    val reason: String,
    val requestKey: String,
)
