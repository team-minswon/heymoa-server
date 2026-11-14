package com.heymoa.billing.domain

import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider

/**
 * PG 상점 범위. contract 가 고정하고 setup·method·cycle·attempt 가 원 contract 로 물려받는다. 생성 뒤 바뀌지 않는다.
 * 같은 상점을 여러 root 가 쓸 수 있어 [merchantId] 자체는 유일하지 않다.
 */
data class ProviderScope(val provider: BillingProvider, val mode: BillingMode, val merchantId: String) {
    init {
        require(merchantId.isNotBlank()) { "merchantId 가 비어 있습니다" }
    }
}

/**
 * cycle·setup 에 굳혀 두는 상품·동의 조건. 나중에 상품표가 바뀌어도 이미 연 업무의 금액·제공량은 이 값이다.
 * 금액·상태는 이 JSON 안에만 두지 않고 열에도 둔다(11번 설계 「저장 관례」).
 */
data class PlanSnapshot(
    val planCode: String,
    val policyVersion: String,
    val amountKrw: Long,
    val currency: String,
    /** 기간당 녹음 제공량(분). **null 이면 무제한**이다(유료 상품). */
    val recordingAllowanceMinutes: Long?,
    val agreementVersion: String,
    val testPaymentNotice: TestPaymentNotice?,
) {
    init {
        require(amountKrw > 0 && (recordingAllowanceMinutes == null || recordingAllowanceMinutes > 0)) {
            "금액은 양수, 제공량은 무제한(null)이거나 양수여야 합니다"
        }
        require(currency == KRW) { "통화는 KRW 만 받습니다: $currency" }
    }

    companion object {
        const val KRW = "KRW"
    }
}

/** 화면에 보이는 카드 표시값. PG 가 이미 마스킹해 준 값만 담는다. */
data class MaskedCard(val issuer: String?, val number: String?, val cardType: String?)

/**
 * 빌링키 같은 PG 비밀값. 문자열 그대로 두면 data class `toString`·로그 인자로 새어 나가므로 감싼다.
 * 원문은 [reveal] 로만 꺼낸다 — 꺼내는 자리가 어댑터·암호화 포트뿐이어야 한다.
 */
class SecretText(private val value: String) {
    init {
        require(value.isNotEmpty()) { "비밀값이 비어 있습니다" }
    }

    fun reveal(): String = value

    override fun toString(): String = "SecretText(****)"

    override fun equals(other: Any?): Boolean = other is SecretText && other.value == value

    override fun hashCode(): Int = value.hashCode()
}

/**
 * 카드 제출 값(APP-1600, 나이스페이 빌키 발급). **요청을 처리하는 동안 메모리에만 있다** — DB·로그·추적·예외 메시지·응답·outbox 어디에도
 * 남기지 않고 `toString` 은 가린다. 모양 검사(자리 수·숫자·Luhn·월)는 요청 DTO 가 먼저 해 400 으로 돌려보낸다. 여기의 `require` 는 그 검사를
 * 지난 값만 온다는 내부 계약이라 실패 메시지에 값을 싣지 않는다.
 */
class CardCredentials(
    val number: String,
    /** MM */
    val expiryMonth: String,
    /** YY */
    val expiryYear: String,
    /** 생년월일 6자리(YYMMDD) 또는 사업자등록번호 10자리. */
    val identity: String,
    /** 비밀번호 앞 2자리. */
    val passwordPrefix: String,
) {
    init {
        require(
            isValidNumber(number) && isValidMonth(expiryMonth) && isDigits(expiryYear, 2) &&
                isValidIdentity(identity) && isDigits(passwordPrefix, 2),
        ) { "카드 정보 모양이 맞지 않습니다" }
    }

    /** 카드 표시용 끝 4자리. 이것만 수단에 남는다. */
    val last4: String get() = number.takeLast(4)

    override fun toString(): String = "CardCredentials(****)"

    companion object {
        /** 나이스페이 `cardNo` 는 16자리까지다. */
        private val NUMBER_LENGTHS = 14..16

        fun isValidNumber(value: String?): Boolean =
            value != null && value.length in NUMBER_LENGTHS && value.all { it in '0'..'9' } && luhn(value)

        fun isValidMonth(value: String?): Boolean = isDigits(value, 2) && value!!.toInt() in 1..12

        fun isValidIdentity(value: String?): Boolean = isDigits(value, 6) || isDigits(value, 10)

        fun isDigits(value: String?, length: Int): Boolean =
            value != null && value.length == length && value.all { it in '0'..'9' }

        private fun luhn(digits: String): Boolean = digits.reversed().mapIndexed { i, c ->
            val d = c - '0'
            if (i % 2 == 1) (d * 2).let { if (it > 9) it - 9 else it } else d
        }.sum() % 10 == 0
    }
}
