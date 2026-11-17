package com.heymoa.billing.domain

import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider

data class ProviderScope(val provider: BillingProvider, val mode: BillingMode, val merchantId: String) {
    init {
        require(merchantId.isNotBlank()) { "merchantId 가 비어 있습니다" }
    }
}

data class PlanSnapshot(
    val planCode: String,
    val policyVersion: String,
    val amountKrw: Long,
    val currency: String,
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

data class MaskedCard(val issuer: String?, val number: String?, val cardType: String?)

class SecretText(private val value: String) {
    init {
        require(value.isNotEmpty()) { "비밀값이 비어 있습니다" }
    }

    fun reveal(): String = value

    override fun toString(): String = "SecretText(****)"

    override fun equals(other: Any?): Boolean = other is SecretText && other.value == value

    override fun hashCode(): Int = value.hashCode()
}

class CardCredentials(
    val number: String,
    val expiryMonth: String,
    val expiryYear: String,
    val identity: String,
    val passwordPrefix: String,
) {
    init {
        require(
            isValidNumber(number) && isValidMonth(expiryMonth) && isDigits(expiryYear, 2) &&
                isValidIdentity(identity) && isDigits(passwordPrefix, 2),
        ) { "카드 정보 모양이 맞지 않습니다" }
    }

    val last4: String get() = number.takeLast(4)

    override fun toString(): String = "CardCredentials(****)"

    companion object {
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
