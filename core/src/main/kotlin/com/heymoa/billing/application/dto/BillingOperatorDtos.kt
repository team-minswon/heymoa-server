package com.heymoa.billing.application.dto

import com.heymoa.billing.domain.BillingReviewKind

/** 운영자가 PG 화면에서 확인한 승인 결과. */
enum class ChargeResolution { APPROVED, NOT_APPROVED }

/** 운영자가 PG 화면에서 확인한 취소 결과. */
enum class RefundResolution { COMPLETED, NOT_COMPLETED }

/** [pgTransactionKey] 는 APPROVED 일 때 PG 결제 키(필수), NOT_APPROVED 면 무시한다. */
data class ResolveChargeAttemptCommand(
    val operatorUserId: String,
    val attemptId: String,
    val outcome: ChargeResolution,
    val pgTransactionKey: String?,
    val reason: String,
    val requestKey: String,
)

/** [pgTransactionKey] 는 COMPLETED 일 때 PG 취소 거래 키(필수), NOT_COMPLETED 면 무시한다. */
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
