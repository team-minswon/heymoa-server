package com.heymoa.billing.infra.toss

/**
 * 「효과가 없다」고 공식 에러 코드 표(https://docs.tosspayments.com/reference/error-codes)로 확인한 업무 거절만의 **허용 목록**이다.
 * 값은 문서가 그 코드에 적은 HTTP 상태이고, 코드와 상태가 **둘 다** 맞아야 확정 거절이다. 그래서 429·409·408·5xx 에 허용 코드가
 * 실려 와도 거절로 확정되지 않는다. 목록에 없는 코드를 거절로 치면 이미 승인된 결제를 실패로 확정할 수 있어서, 새 코드·모르는 코드는
 * 호출부가 Unknown 으로 둔다. 넣은 것과 넣지 않은 것의 근거는 README 표.
 */
internal object TossErrorCodes {
    /** 자동결제 승인. */
    val CHARGE_DECLINED: Map<String, Int> = mapOf(
        "INVALID_STOPPED_CARD" to 400,
        "INVALID_REJECT_CARD" to 400,
        "INVALID_CARD_EXPIRATION" to 400,
        "INVALID_CARD_NUMBER" to 400,
        "INVALID_CARD_LOST_OR_STOLEN" to 400,
        "NOT_SUPPORTED_CARD_TYPE" to 400,
        "NOT_REGISTERED_CARD_COMPANY" to 400,
        "BELOW_MINIMUM_AMOUNT" to 400,
        "INVALID_BILL_KEY_REQUEST" to 400,
        "REJECT_CARD_PAYMENT" to 403,
        "REJECT_ACCOUNT_PAYMENT" to 403,
        "REJECT_CARD_COMPANY" to 403,
        "EXCEED_MAX_AUTH_COUNT" to 403,
        "KYC_BLOCKED" to 403,
    )

    /** 빌링키 발급. INVALID_BILL_KEY_REQUEST 는 이미 쓴 authKey 재전송과 구분되지 않을 수 있어 뺐다. */
    val ISSUE_REJECTED: Map<String, Int> = mapOf(
        "INVALID_STOPPED_CARD" to 400,
        "INVALID_REJECT_CARD" to 400,
        "INVALID_CARD_EXPIRATION" to 400,
        "INVALID_CARD_NUMBER" to 400,
        "INVALID_CARD_PASSWORD" to 400,
        "INVALID_CARD_IDENTITY" to 400,
        "INVALID_BIRTH_DAY_FORMAT" to 400,
        "NOT_SUPPORTED_CARD_TYPE" to 400,
        "NOT_REGISTERED_CARD_COMPANY" to 400,
        "REJECT_CARD_COMPANY" to 403,
        "REJECT_ACCOUNT_PAYMENT" to 403,
        "EXCEED_MAX_AUTH_COUNT" to 403,
    )

    val CANCEL_REJECTED: Map<String, Int> = mapOf(
        "REFUND_REJECTED" to 400,
        "NOT_MATCHES_REFUNDABLE_AMOUNT" to 400,
        "EXCEED_CANCEL_AMOUNT_DISCOUNT_AMOUNT" to 400,
        "NOT_CANCELABLE_PAYMENT" to 403,
        "NOT_CANCELABLE_AMOUNT" to 403,
        "EXCEED_MAX_REFUND_DUE" to 403,
        "EXCEED_CANCEL_LIMIT" to 403,
        "NOT_ALLOWED_PARTIAL_REFUND" to 403,
        "NOT_ALLOWED_PARTIAL_REFUND_WAITING_DEPOSIT" to 403,
        "NOT_CANCELABLE_PAYMENT_FOR_DORMANT_USER" to 403,
    )

    val ALREADY_CANCELED: Map<String, Int> = mapOf("ALREADY_CANCELED_PAYMENT" to 400, "ALREADY_REFUND_PAYMENT" to 400)

    val PAYMENT_NOT_FOUND: Set<String> = setOf("NOT_FOUND_PAYMENT", "NOT_FOUND")
}
