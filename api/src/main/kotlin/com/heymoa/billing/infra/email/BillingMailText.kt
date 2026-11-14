package com.heymoa.billing.infra.email

import com.heymoa.shared.domain.Language
import java.text.NumberFormat
import java.util.Locale

/**
 * 결제 완료·환불 완료(APP-1560)·결제 미승인(APP-1600) 메일의 문구 전부. 메일 언어마다 한 벌이고 템플릿·평문은 이 값만 그린다 — 문구를 고칠 때는 이 파일 하나만 본다.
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

    /** 결제 미승인 문구 한 벌. 본문은 [paragraphs] 세 문장을 차례로 그린다. */
    class NotApproved(
        val title: String,
        val heading: String,
        val preheader: String,
        val workspaceLabel: String,
        val productLabel: String,
        val amountLabel: String,
        val testNotice: String,
        val paragraphs: List<String>,
        val actionLabel: String,
        val amount: (Long) -> String,
    )

    /**
     * 결제 메일 맨 아래 판매자 정보(전자상거래법 표시 사항). 빈 값은 그 항목을 그리지 않는다.
     * 값은 사업자등록증 기준, web `lib/business-info.ts` 와 같이 고친다.
     */
    class Seller(
        val name: String,
        val owner: String,
        val registration: String,
        val mailOrder: String,
        val address: String,
        val phone: String,
        val email: String,
    ) {
        fun values() = listOf(name, owner, registration, mailOrder, address, phone, email)
    }

    /** 문의 한 줄과 판매자 정보 제목·`라벨 to 값` 줄. 영어 메일도 값은 한국어 그대로다. */
    class SellerInfo(val inquiry: String, val heading: String, val rows: List<Pair<String, String>>)

    val SELLER = Seller(
        name = "헤이모아",
        owner = "이민형",
        registration = "267-13-02974",
        mailOrder = "",
        address = "부산광역시 연제구 고분로 200, 111동 104호(연산동, 연산엘지아파트)",
        phone = "010-4887-4960",
        email = "lmh01048874960@gmail.com",
    )

    private const val INQUIRY_EMAIL = "team.minswon@gmail.com"

    // 라벨은 web 푸터(`landing.footer.business`)와 같은 낱말이고 순서는 Seller.values() 와 같다
    private val KO_SELLER_LABELS = listOf("상호", "대표자", "사업자등록번호", "통신판매업 신고번호", "주소", "전화", "전자우편")
    private val EN_SELLER_LABELS = listOf(
        "Company",
        "Representative",
        "Business registration no.",
        "Mail-order business report no.",
        "Address",
        "Phone",
        "Email",
    )

    fun seller(language: Language, seller: Seller = SELLER): SellerInfo = when (language) {
        Language.KO -> SellerInfo(
            "결제·환불 문의는 앱의 「문의·피드백」 또는 $INQUIRY_EMAIL 으로 보내 주세요.",
            "판매자 정보",
            sellerRows(KO_SELLER_LABELS, seller),
        )

        Language.EN -> SellerInfo(
            "For payment or refund questions, use Help & feedback in the app or email $INQUIRY_EMAIL.",
            "Seller information",
            sellerRows(EN_SELLER_LABELS, seller),
        )
    }

    /** 평문 메일 끝에 붙이는 덩어리. 앞에 빈 줄 하나를 둔다. */
    fun sellerText(language: Language): String {
        val info = seller(language)
        return (listOf("", info.inquiry, "", info.heading) + info.rows.map { "${it.first}: ${it.second}" })
            .joinToString("\n")
    }

    private fun sellerRows(labels: List<String>, seller: Seller) =
        labels.zip(seller.values()).filter { it.second.isNotBlank() }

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
        refundPolicy = "결제일부터 7일 이내에 요청하고, 그 결제 기간에 워크스페이스 전체의 녹음 시간 합계가 20시간 이하이면 전액 환불받을 수 있습니다. " +
            "환불은 앱의 「문의·피드백」으로 요청해 주세요.",
        termsLabel = "이용약관 제13조(환불)",
        autoRenew = "해지하지 않으면 다음 결제 예정일에 같은 금액이 자동으로 결제됩니다. 해지는 결제 관리 화면에서 할 수 있습니다.",
        actionLabel = "내 결제 내역 보기",
        amount = { "${won(it)}원(부가세 포함)" },
    )

    private val EN_COMPLETED = Completed(
        title = "HeyMoa Pro payment complete",
        heading = "Your Pro payment is complete",
        preheader = "See your payment amount and billing period.",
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
        "You can get a full refund if you request it within 7 days of payment and the total recording time " +
            "across the entire workspace during that billing period is 20 hours or less. " +
            "To request a refund, use Help & feedback in the app.",
        termsLabel = "Terms of Service, Section 13 (Refunds)",
        autoRenew = "Unless you cancel, the same amount will be charged automatically on the next payment date. " +
            "You can cancel from the billing page.",
        actionLabel = "View my payments",
        amount = { "KRW ${won(it)} (VAT included)" },
    )

    private val KO_REFUNDED = Refunded(
        title = "HeyMoa 환불 완료",
        heading = "환불이 완료되었습니다",
        preheader = "환불 금액과 일시를 알려 드립니다.",
        workspaceLabel = "워크스페이스",
        amountLabel = "환불 금액",
        refundedAtLabel = "환불 일시",
        paidAtLabel = "원 결제 일시",
        cardDelay = "카드사에 따라 환불 금액이 카드 대금에 반영되기까지 며칠 걸릴 수 있습니다.",
        proEnded = "이 환불로 Pro 이용이 종료되었습니다.",
        autoCanceled = "결제를 Pro 이용에 반영할 수 없어 전액 취소했습니다.",
        testNotice = KO_TEST_NOTICE,
        actionLabel = "내 결제 내역 보기",
        amount = { "${won(it)}원" },
    )

    private val EN_REFUNDED = Refunded(
        title = "HeyMoa refund complete",
        heading = "Your payment has been refunded",
        preheader = "See your refund amount and date.",
        workspaceLabel = "Workspace",
        amountLabel = "Refund amount",
        refundedAtLabel = "Refunded at",
        paidAtLabel = "Original payment",
        cardDelay = "Depending on your card issuer, it may take a few days for the refund to appear " +
            "on your card statement.",
        proEnded = "Your Pro access has ended because of this refund.",
        autoCanceled = "We couldn't apply this payment to Pro, so we canceled it in full.",
        testNotice = EN_TEST_NOTICE,
        actionLabel = "View my payments",
        amount = { "KRW ${won(it)}" },
    )

    private val KO_NOT_APPROVED = NotApproved(
        title = "HeyMoa 결제 미승인",
        heading = "결제가 승인되지 않았습니다",
        preheader = "요금은 청구되지 않았습니다.",
        workspaceLabel = KO_COMPLETED.workspaceLabel,
        productLabel = KO_COMPLETED.productLabel,
        amountLabel = "금액",
        testNotice = KO_TEST_NOTICE,
        paragraphs = listOf(
            "확인이 지연되던 결제는 승인되지 않았습니다. 요금은 청구되지 않았습니다.",
            "Pro를 시작하려면 카드를 다시 등록해 결제해 주세요.",
            "카드 명세서에 이 결제가 보이면 문의·피드백으로 알려 주세요.",
        ),
        actionLabel = "요금제 보기",
        amount = KO_COMPLETED.amount,
    )

    private val EN_NOT_APPROVED = NotApproved(
        title = "HeyMoa payment not approved",
        heading = "Your payment was not approved",
        preheader = "You have not been charged.",
        workspaceLabel = EN_COMPLETED.workspaceLabel,
        productLabel = EN_COMPLETED.productLabel,
        amountLabel = EN_COMPLETED.amountLabel,
        testNotice = EN_TEST_NOTICE,
        paragraphs = listOf(
            "The payment we were still confirming was not approved. You have not been charged.",
            "To start Pro, register your card again and pay.",
            "If this payment appears on your card statement, let us know through Help & feedback.",
        ),
        actionLabel = "View plans",
        amount = EN_COMPLETED.amount,
    )

    fun completed(language: Language): Completed = when (language) {
        Language.KO -> KO_COMPLETED
        Language.EN -> EN_COMPLETED
    }

    fun refunded(language: Language): Refunded = when (language) {
        Language.KO -> KO_REFUNDED
        Language.EN -> EN_REFUNDED
    }

    fun notApproved(language: Language): NotApproved = when (language) {
        Language.KO -> KO_NOT_APPROVED
        Language.EN -> EN_NOT_APPROVED
    }
}
