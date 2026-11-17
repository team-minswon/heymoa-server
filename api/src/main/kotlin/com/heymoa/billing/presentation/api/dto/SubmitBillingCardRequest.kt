package com.heymoa.billing.presentation.api.dto

import com.heymoa.billing.domain.CardCredentials
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern

class SubmitBillingCardRequest(
    @field:NotNull @field:Pattern(regexp = "[0-9]{14,16}", message = "카드번호는 14~16자리 숫자여야 합니다")
    val cardNumber: String?,
    @field:NotNull @field:Pattern(regexp = "0[1-9]|1[0-2]", message = "유효기간 월은 01~12 여야 합니다")
    val expiryMonth: String?,
    @field:NotNull @field:Pattern(regexp = "[0-9]{2}", message = "유효기간 연도는 2자리 숫자여야 합니다")
    val expiryYear: String?,
    @field:NotNull
    @field:Pattern(regexp = "[0-9]{6}|[0-9]{10}", message = "생년월일 6자리 또는 사업자등록번호 10자리여야 합니다")
    val identity: String?,
    @field:NotNull @field:Pattern(regexp = "[0-9]{2}", message = "비밀번호 앞 2자리 숫자여야 합니다")
    val passwordPrefix: String?,
) {
    @get:AssertTrue(message = "카드번호가 올바르지 않습니다")
    val cardNumberChecksumValid: Boolean
        get() = cardNumber?.matches(DIGITS) != true || CardCredentials.isValidNumber(cardNumber)

    fun toCredentials() = CardCredentials(
        requireNotNull(cardNumber),
        requireNotNull(expiryMonth),
        requireNotNull(expiryYear),
        requireNotNull(identity),
        requireNotNull(passwordPrefix),
    )

    override fun toString(): String = "SubmitBillingCardRequest(****)"

    private companion object {
        val DIGITS = Regex("[0-9]{14,16}")
    }
}
