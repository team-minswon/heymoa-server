package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

data class PaymentCompletedEmail(
    val attemptId: String,
    override val to: String,
    val workspaceName: String,
    val productName: String,
    val amountKrw: Long,
    val paidAt: Instant,
    val period: BillingPeriod,
    val nextChargeAt: Instant?,
    val cardLabel: String?,
    val receiptUrl: String?,
    val testPayment: Boolean,
    val billingUrl: String,
    val termsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.PAYMENT_COMPLETED
    override val referenceId get() = attemptId
    override val fromName get() = "HeyMoa"
}

data class PaymentRefundedEmail(
    val refundId: String,
    override val to: String,
    val workspaceName: String,
    val amountKrw: Long,
    val refundedAt: Instant,
    val paidAt: Instant?,
    val outcome: Outcome?,
    val testPayment: Boolean,
    val billingUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.PAYMENT_REFUNDED
    override val referenceId get() = refundId
    override val fromName get() = "HeyMoa"

    enum class Outcome {
        PRO_ENDED,

        AUTO_CANCELED,
    }
}

data class PaymentNotApprovedEmail(
    val attemptId: String,
    override val to: String,
    val workspaceName: String,
    val productName: String,
    val amountKrw: Long,
    val testPayment: Boolean,
    val billingUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.PAYMENT_NOT_APPROVED
    override val referenceId get() = attemptId
    override val fromName get() = "HeyMoa"
}

data class PaymentDeclinedEmail(
    val cycleId: String,
    override val to: String,
    val workspaceName: String,
    val amountKrw: Long,
    val graceEndsAt: Instant,
    val testPayment: Boolean,
    val billingUrl: String,
    override val language: Language = Language.KO,
    val autoRetry: Boolean = false,
) : EmailMessage {
    override val kind get() = MailKind.PAYMENT_DECLINED
    override val referenceId get() = cycleId
    override val fromName get() = "HeyMoa"
}
