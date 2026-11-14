package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

/**
 * 결제 완료 안내 한 통(APP-1560). 결제자에게 가는 거래 안내라 필수 메일이다. 카드는 PG 가 이미 가린 표시값([cardLabel])만 싣고
 * 카드 번호·빌링키·주문번호는 싣지 않는다. [nextChargeAt] 이 없으면(해지 예약) 다음 결제 예정일과 자동 결제 안내를 그리지 않는다.
 */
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
    /** 공급자가 「실제로 청구되지 않는 시험 결제」라고 선언한 결제다. */
    val testPayment: Boolean,
    val billingUrl: String,
    val termsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.PAYMENT_COMPLETED
    override val referenceId get() = attemptId
    override val fromName get() = "HeyMoa"
}

/** 환불 완료 안내 한 통(APP-1560). 필수 메일이다. 끝 문장은 [outcome] 두 갈래 중 하나이거나 없다. */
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
        /** 이 환불로 Pro 이용이 끝났다. */
        PRO_ENDED,

        /** 권한을 줄 수 없던 승인을 자동으로 전액 취소했다(보상 환불). */
        AUTO_CANCELED,
    }
}

/**
 * 결제 미승인 안내 한 통(APP-1600). 결과 불명으로 「확인 중」을 본 첫 구매가 거절로 확정됐을 때 결제자에게 가는 필수 메일이다. 거절 사유 코드·카드
 * 번호·빌링키·주문번호는 싣지 않는다.
 */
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
