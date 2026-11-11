package com.heymoa.billing.domain

import java.time.Instant

/**
 * 등록된 결제 수단(`billing_payment_methods`). 빌링키 원문은 저장하지 않는다 — 암호문([billingKeyCiphertext])과 keyed HMAC 지문
 * ([billingKeyFingerprint])만 둔다. 암호화는 포트가 하고 이 모델은 바이트만 나른다. root 당 ACTIVE 하나다.
 */
class PaymentMethod private constructor(
    val id: String?,
    val subscriptionId: String,
    val contractId: String,
    val scope: ProviderScope,
    val payerUserId: String,
    val methodVersion: Long,
    val providerCustomerKey: String?,
    billingKeyCiphertext: ByteArray?,
    val billingKeyFingerprint: ByteArray,
    val encryptionKeyVersion: String,
    status: MethodStatus,
    val consentVersion: String,
    val consentedAt: Instant,
    val maskedCard: MaskedCard?,
    val createdAt: Instant?,
) {
    var status: MethodStatus = status
        private set

    /** 키 폐기 뒤에는 null 이다. 미확정 사용을 해결하기 전에는 지우지 않는다. */
    var billingKeyCiphertext: ByteArray? = billingKeyCiphertext
        private set

    init {
        require(methodVersion >= 1)
        require(status != MethodStatus.ACTIVE || billingKeyCiphertext != null) { "ACTIVE 수단은 빌링키 암호문이 있어야 합니다" }
    }

    fun activate() = moveTo(MethodStatus.ACTIVE)

    fun retire() = moveTo(MethodStatus.RETIRED)

    fun revoke() = moveTo(MethodStatus.REVOKED)

    private fun moveTo(next: MethodStatus) {
        check(status.canTransitionTo(next)) { "수단 상태 전이가 허용되지 않습니다: $status -> $next, methodId=$id" }
        status = next
    }

    companion object {
        fun candidate(
            contract: Contract,
            payerUserId: String,
            methodVersion: Long,
            providerCustomerKey: String?,
            billingKeyCiphertext: ByteArray,
            billingKeyFingerprint: ByteArray,
            encryptionKeyVersion: String,
            consentVersion: String,
            consentedAt: Instant,
            maskedCard: MaskedCard?,
        ): PaymentMethod = PaymentMethod(
            id = null,
            subscriptionId = contract.subscriptionId,
            contractId = requireNotNull(contract.id) { "저장되지 않은 계약입니다" },
            scope = contract.scope,
            payerUserId = payerUserId,
            methodVersion = methodVersion,
            providerCustomerKey = providerCustomerKey,
            billingKeyCiphertext = billingKeyCiphertext,
            billingKeyFingerprint = billingKeyFingerprint,
            encryptionKeyVersion = encryptionKeyVersion,
            status = MethodStatus.CANDIDATE,
            consentVersion = consentVersion,
            consentedAt = consentedAt,
            maskedCard = maskedCard,
            createdAt = null,
        )

        fun restore(
            id: String,
            subscriptionId: String,
            contractId: String,
            scope: ProviderScope,
            payerUserId: String,
            methodVersion: Long,
            providerCustomerKey: String?,
            billingKeyCiphertext: ByteArray?,
            billingKeyFingerprint: ByteArray,
            encryptionKeyVersion: String,
            status: MethodStatus,
            consentVersion: String,
            consentedAt: Instant,
            maskedCard: MaskedCard?,
            createdAt: Instant,
        ): PaymentMethod = PaymentMethod(
            id, subscriptionId, contractId, scope, payerUserId, methodVersion, providerCustomerKey,
            billingKeyCiphertext, billingKeyFingerprint, encryptionKeyVersion, status, consentVersion, consentedAt,
            maskedCard, createdAt,
        )
    }
}
