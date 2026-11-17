package com.heymoa.billing.application.dto

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.billing.domain.TestPaymentNotice
import java.time.Instant

data class WorkspaceBillingResult(
    val workspaceId: String,
    val enforced: Boolean,
    val status: SubscriptionStatus? = null,
    val closedReason: SubscriptionClosedReason? = null,
    val product: BillingProductView? = null,
    val currentPeriod: BillingPeriod? = null,
    val cancelAtPeriodEnd: Boolean = false,
    val pastDueEndsAt: Instant? = null,
    val entitlement: BillingEntitlementView? = null,
    val mySetupId: String? = null,
    val teamSetupInProgress: Boolean = false,
    val latestAttemptStatus: AttemptStatus? = null,
    val allowedActions: List<BillingAction> = emptyList(),
    val detail: BillingAdminDetail? = null,
)

data class BillingProductView(
    val planCode: String,
    val policyVersion: String,
    val amountKrw: Long,
    val currency: String,
    val recordingAllowanceMinutes: Long?,
    val freeRecordingAllowanceMinutes: Long,
    val agreementVersion: String,
    val testPaymentNotice: TestPaymentNotice?,
)

data class BillingEntitlementView(
    val kind: GrantSourceKind,
    val planCode: String,
    val recordingAllowanceMinutes: Long?,
    val period: BillingPeriod?,
)

data class BillingAdminDetail(
    val subscriptionVersion: Long,
    val openCycleId: String?,
    val latestAttempt: BillingAttemptSummary?,
    val refundedAttempt: BillingAttemptSummary? = null,
    val methodVersion: Long?,
    val maskedCard: MaskedCard?,
    val methodPayerIsMe: Boolean,
    val currentPaymentId: String? = null,
    val methodId: String? = null,
    val nextChargeAmountKrw: Long? = null,
)

data class ChangeBillingSubscriptionCommand(
    val workspaceId: String,
    val userId: String,
    val requestKey: String,
    val expectedVersion: Long,
)

data class BillingSubscriptionState(
    val subscriptionId: String,
    val status: SubscriptionStatus,
    val cancelAtPeriodEnd: Boolean,
    val currentPeriod: BillingPeriod?,
    val version: Long,
)

data class RequestOperatorRefundCommand(
    val operatorUserId: String,
    val paymentAttemptId: String,
    val reason: String,
    val requestKey: String,
)

data class BillingRefundRequested(
    val refundId: String,
    val paymentAttemptId: String,
    val amountKrw: Long,
    val origin: RefundOrigin,
    val status: RefundStatus,
)

data class DeleteBillingPaymentMethodCommand(val workspaceId: String, val userId: String, val methodId: String)

data class BillingPaymentDetail(
    val paymentId: String,
    val workspaceId: String,
    val workspaceName: String,
    val cycleId: String,
    val kind: CycleKind,
    val cycleStatus: CycleStatus,
    val attemptNumber: Int,
    val status: AttemptStatus,
    val amountKrw: Long,
    val currency: String,
    val period: BillingPeriod?,
    val completedAt: Instant?,
    val errorCode: String?,
    val maskedCard: MaskedCard?,
    val payerIsMe: Boolean,
    val refundStatus: RefundStatus?,
    val refundOrigin: RefundOrigin?,
    val receiptUrl: String?,
)

data class WorkspaceBillingPayment(val payment: BillingPaymentDetail, val payerName: String?)
