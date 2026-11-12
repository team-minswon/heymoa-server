package com.heymoa.billing.infra.email

import com.heymoa.shared.domain.Language
import java.text.NumberFormat
import java.util.Locale

/**
 * 결제 완료·환불 완료 메일(APP-1560)의 문구 전부. 메일 언어마다 한 벌이고 템플릿·평문은 이 값만 그린다 — 문구를 고칠 때는 이 파일 하나만 본다.
 * 환불 반영까지 걸리는 날수처럼 우리가 정하지 않은 것은 단정하지 않는다.
 */
object BillingMailText {
    /** 결제 완료 문구 한 벌. */
    class Completed(
        val title: String,
        val heading: String,
        val preheader: String,
        val workspaceLabel: String,
        val productLabel: String,
        val amountLabel: String,
        val paidAtLabel: String,
        val periodLabel: String,
        val nextChargeLabel: String,
        val cardLabel: String,
        val testNotice: String,
        val receiptLabel: String,
        val refundPolicy: String,
        val termsLabel: String,
        val autoRenew: String,
        val actionLabel: String,
        val amount: (Long) -> String,
    )

    /** 환불 완료 문구 한 벌. */
    class Refunded(
        val title: String,
        val heading: String,
        val preheader: String,
        val workspaceLabel: String,
        val amountLabel: String,
        val refundedAtLabel: String,
        val paidAtLabel: String,
        val cardDelay: String,
        val proEnded: String,
        val autoCanceled: String,
        val testNotice: String,
        val actionLabel: String,
        val amount: (Long) -> String,
    )

    private fun won(amount: Long) = NumberFormat.getIntegerInstance(Locale.KOREA).format(amount)

    private const val KO_TEST_NOTICE = "시험 결제라 실제로 청구되지 않습니다."
    private const val EN_TEST_NOTICE = "This is a test payment, so you were not actually charged."

    private val KO_COMPLETED = Completed(
        title = "HeyMoa Pro 결제 완료",
        heading = "Pro 결제가 완료되었습니다",
        preheader = "결제 금액과 이용 기간을 알려 드립니다.",
        workspaceLabel = "워크스페이스",
        productLabel = "상품",
        amountLabel = "결제 금액",
        paidAtLabel = "결제 일시",
        periodLabel = "이용 기간",
        nextChargeLabel = "다음 결제 예정일",
        cardLabel = "결제 수단",
        testNotice = KO_TEST_NOTICE,
        receiptLabel = "영수증 보기",
        refundPolicy = "결제일부터 7일 이내이고 이번 결제 기간의 녹음 시간 합계가 20시간 이하이면 전액 환불받으실 수 있습니다. " +
            "환불은 앱의 「문의·피드백」으로 요청해 주세요.",
        termsLabel = "이용약관 제13조(환불)",
        autoRenew = "해지하지 않으시면 다음 결제 예정일에 같은 금액이 자동으로 결제됩니다. 해지는 결제 관리 화면에서 하실 수 있습니다.",
        actionLabel = "결제 내역 보기",
        amount = { "${won(it)}원(부가세 포함)" },
    )

    private val EN_COMPLETED = Completed(
        title = "HeyMoa Pro payment complete",
        heading = "Your Pro payment is complete",
        preheader = "Here are your payment amount and billing period.",
        workspaceLabel = "Workspace",
        productLabel = "Plan",
        amountLabel = "Amount",
        paidAtLabel = "Paid at",
        periodLabel = "Billing period",
        nextChargeLabel = "Next payment",
        cardLabel = "Payment method",
        testNotice = EN_TEST_NOTICE,
        receiptLabel = "View receipt",
        refundPolicy =
        "You can get a full refund within 7 days of payment if your total recording time in this billing " +
            "period is 20 hours or less. To request a refund, use Help & feedback in the app.",
        termsLabel = "Terms of Service, Article 13 (Refunds)",
        autoRenew = "Unless you cancel, the same amount will be charged automatically on the next payment date. " +
            "You can cancel from the billing page.",
        actionLabel = "View payment history",
        amount = { "KRW ${won(it)} (VAT included)" },
    )

    private val KO_REFUNDED = Refunded(
        title = "HeyMoa 결제 환불",
        heading = "결제가 환불되었습니다",
        preheader = "환불 금액과 일시를 알려 드립니다.",
        workspaceLabel = "워크스페이스",
        amountLabel = "환불 금액",
        refundedAtLabel = "환불 일시",
        paidAtLabel = "원 결제 일시",
        cardDelay = "카드사에 따라 환불이 실제로 반영되기까지 며칠이 걸릴 수 있습니다.",
        proEnded = "이 환불로 Pro 이용이 종료되었습니다.",
        autoCanceled = "결제를 Pro 이용에 반영할 수 없어 전액 취소했습니다.",
        testNotice = KO_TEST_NOTICE,
        actionLabel = "결제 내역 보기",
        amount = { "${won(it)}원" },
    )

    private val EN_REFUNDED = Refunded(
        title = "HeyMoa payment refund",
        heading = "Your payment has been refunded",
        preheader = "Here are your refund amount and date.",
        workspaceLabel = "Workspace",
        amountLabel = "Refund amount",
        refundedAtLabel = "Refunded at",
        paidAtLabel = "Original payment",
        cardDelay = "Depending on your card issuer, it may take a few days for the refund to appear.",
        proEnded = "Your Pro plan has ended with this refund.",
        autoCanceled = "We couldn't apply this payment to Pro, so we canceled it in full.",
        testNotice = EN_TEST_NOTICE,
        actionLabel = "View payment history",
        amount = { "KRW ${won(it)}" },
    )

    fun completed(language: Language): Completed = when (language) {
        Language.KO -> KO_COMPLETED
        Language.EN -> EN_COMPLETED
    }

    fun refunded(language: Language): Refunded = when (language) {
        Language.KO -> KO_REFUNDED
        Language.EN -> EN_REFUNDED
    }
}
