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

    val testPaymentNotice: TestPaymentNotice? get() = TestPaymentNotice.of(provider, mode)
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
 * 빌링키·authKey 같은 PG 비밀값. 문자열 그대로 두면 data class `toString`·로그 인자로 새어 나가므로 감싼다.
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
