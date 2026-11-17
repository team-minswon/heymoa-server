package com.heymoa.billing.application.dto

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.CardCredentials
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingProvider
import java.time.Instant

data class CreateBillingSetupCommand(
    val workspaceId: String,
    val userId: String,
    val purpose: SetupPurpose,
    val requestKey: String,
    val expectedProductVersion: String,
    val agreementVersion: String,
)

data class BillingSetupCreated(
    val setupId: String,
    val purpose: SetupPurpose,
    val status: SetupStatus,
    val planCode: String,
    val amountKrw: Long,
    val currency: String,
    val recordingAllowanceMinutes: Long?,
    val agreementVersion: String,
    val provider: BillingProvider,
    val testPaymentNotice: TestPaymentNotice?,
    val expiresAt: Instant,
    val created: Boolean,
)

data class SubmitBillingCardCommand(
    val workspaceId: String,
    val userId: String,
    val setupId: String,
    val card: CardCredentials,
)

data class CancelBillingSetupCommand(val workspaceId: String, val userId: String, val setupId: String)

enum class SetupStage {
    CARD_AUTH_REQUIRED,
    BILLING_KEY,
    PAYMENT,
    ACCESS,
    COMPLETED,
    CLOSED,
    ACCESS_LOST,
}

enum class SetupProgress {
    WAITING,
    PROCESSING,
    UNKNOWN,
    DECLINED,
    ACTION_REQUIRED,
    COMPLETED,
    CANCELED,
    EXPIRED,
}

enum class BillingAction {
    START_PURCHASE,

    CONTINUE_SETUP,
    CANCEL_SETUP,
    REFRESH_STATUS,

    CANCEL_SUBSCRIPTION,
    RESUME_SUBSCRIPTION,
    CHANGE_CARD,
    DELETE_PAYMENT_METHOD,
}

data class BillingAttemptSummary(
    val attemptId: String,
    val cycleId: String,
    val attemptNumber: Int,
    val status: AttemptStatus,
    val errorCode: String?,
    val requiresManualReview: Boolean,
    val refundStatus: RefundStatus? = null,
    val refundOrigin: RefundOrigin? = null,
)

data class BillingSetupStatusResult(
    val setupId: String,
    val workspaceId: String?,
    val purpose: SetupPurpose,
    val setupStatus: SetupStatus,
    val stage: SetupStage,
    val status: SetupProgress,
    val allowedActions: List<BillingAction>,
    val pollAfterSeconds: Int?,
    val amountKrw: Long?,
    val provider: BillingProvider?,
    val planCode: String?,
    val testPaymentNotice: TestPaymentNotice?,
    val failureCode: String?,
    val originAttempt: BillingAttemptSummary?,
    val latestAttempt: BillingAttemptSummary?,
    val paidPeriod: BillingPeriod?,
)
