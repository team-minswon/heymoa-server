package com.heymoa.billing.infra.toss

/**
 * 「효과가 없다」고 공식 에러 코드 표(https://docs.tosspayments.com/reference/error-codes)로 확인한 4xx 업무 오류만의 **허용 목록**이다.
 * 목록에 없는 코드를 거절로 치면 이미 승인된 결제를 실패로 확정할 수 있어서, 새 코드·모르는 코드는 호출부가 Unknown 으로 둔다.
 */
internal object TossErrorCodes {
    /** 자동결제 승인: 카드 거절·한도·정지·잘못된 빌링키. DUPLICATED_ORDER_ID·NOT_MATCHES_CUSTOMER_KEY 는 일부러 뺐다(조회·점검 대상). */
    val CHARGE_DECLINED: Set<String> = setOf(
        "INVALID_STOPPED_CARD",
        "INVALID_REJECT_CARD",
        "INVALID_CARD_EXPIRATION",
        "INVALID_CARD_NUMBER",
        "INVALID_CARD_LOST_OR_STOLEN",
        "NOT_SUPPORTED_CARD_TYPE",
        "REJECT_CARD_PAYMENT",
        "REJECT_ACCOUNT_PAYMENT",
        "REJECT_CARD_COMPANY",
        "INVALID_BILL_KEY_REQUEST",
    )

    /** 빌링키 발급. INVALID_BILL_KEY_REQUEST 는 이미 쓴 authKey 재전송과 구분되지 않을 수 있어 뺐다. */
    val ISSUE_REJECTED: Set<String> = setOf(
        "INVALID_STOPPED_CARD",
        "INVALID_REJECT_CARD",
        "INVALID_CARD_EXPIRATION",
        "INVALID_CARD_NUMBER",
        "INVALID_CARD_IDENTITY",
        "NOT_SUPPORTED_CARD_TYPE",
        "NOT_REGISTERED_CARD_COMPANY",
        "REJECT_CARD_COMPANY",
    )

    val CANCEL_REJECTED: Set<String> = setOf(
        "REFUND_REJECTED",
        "NOT_CANCELABLE_PAYMENT",
        "NOT_CANCELABLE_AMOUNT",
        "EXCEED_MAX_REFUND_DUE",
        "EXCEED_CANCEL_LIMIT",
        "NOT_MATCHES_REFUNDABLE_AMOUNT",
    )

    val ALREADY_CANCELED: Set<String> = setOf("ALREADY_CANCELED_PAYMENT", "ALREADY_REFUND_PAYMENT")

    val PAYMENT_NOT_FOUND: Set<String> = setOf("NOT_FOUND_PAYMENT", "NOT_FOUND")
}
