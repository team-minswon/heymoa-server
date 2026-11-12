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
    keyDeletionRequestedAt: Instant? = null,
    keyDeletionNextAt: Instant? = null,
    keyDeletionAttempts: Int = 0,
    keyDeletionManualReview: Boolean = false,
) {
    var status: MethodStatus = status
        private set

    /** 키 폐기 뒤에는 null 이다. 미확정 사용을 해결하기 전에는 지우지 않는다. */
    var billingKeyCiphertext: ByteArray? = billingKeyCiphertext
        private set

    /** 빌링키 삭제 의도를 남긴 시각(APP-1559). 있으면 이 수단으로 다시 청구하지 않고, 삭제 worker 가 PG 에서 지운 뒤 암호문을 비운다. */
    var keyDeletionRequestedAt: Instant? = keyDeletionRequestedAt
        private set

    /** 삭제 worker 가 다음에 집을 시각. 미정산 거래가 있거나 PG 결과를 모르면 미룬다. */
    var keyDeletionNextAt: Instant? = keyDeletionNextAt
        private set

    /** PG 에 삭제를 보낸 횟수. 한도에 닿으면 [keyDeletionManualReview] 로 멈춘다. */
    var keyDeletionAttempts: Int = keyDeletionAttempts
        private set

    /** 삭제를 한도까지 보내고도 결과를 몰라 자동 재시도를 멈췄다. 사람이 PG 관리 화면에서 확인한다. */
    var keyDeletionManualReview: Boolean = keyDeletionManualReview
        private set

    val keyDeletionPending: Boolean get() = keyDeletionRequestedAt != null && billingKeyCiphertext != null

    init {
        require(methodVersion >= 1 && keyDeletionAttempts >= 0)
        require(status != MethodStatus.ACTIVE || billingKeyCiphertext != null) { "ACTIVE 수단은 빌링키 암호문이 있어야 합니다" }
    }

    fun activate() = moveTo(MethodStatus.ACTIVE)

    fun retire() = moveTo(MethodStatus.RETIRED)

    fun revoke() = moveTo(MethodStatus.REVOKED)

    /**
     * 빌링키 삭제 의도. ACTIVE 면 REVOKED 로 내려 더는 청구에 쓰지 않는다(RETIRED 는 그대로). 이미 요청했거나 암호문이 없으면 무효과다.
     * PG 호출은 TX 밖의 worker 가 하고, 거래 기록(승인·환불 행)은 지우지 않는다.
     */
    fun requestKeyDeletion(at: Instant) {
        if (keyDeletionRequestedAt != null || billingKeyCiphertext == null) return
        if (status == MethodStatus.ACTIVE) revoke()
        keyDeletionRequestedAt = at
        keyDeletionNextAt = at
    }

    /** worker 가 보내기 전 다음 시각으로 미룬다(같은 키를 남이 겹쳐 집지 않게, 또는 미정산 대기). */
    fun postponeKeyDeletion(next: Instant, sent: Boolean) {
        check(keyDeletionPending) { "삭제 대기 중인 수단이 아닙니다: methodId=$id" }
        keyDeletionNextAt = next
        if (sent) keyDeletionAttempts++
    }

    /** 삭제 재시도를 멈추고 수동 확인으로 넘긴다. 암호문·의도는 남긴다(지워졌는지 모른다). */
    fun haltKeyDeletion() {
        check(keyDeletionPending) { "삭제 대기 중인 수단이 아닙니다: methodId=$id" }
        keyDeletionManualReview = true
        keyDeletionNextAt = null
    }

    /**
     * PG 에서 지웠거나, 같은 키를 다른 살아 있는 수단이 가리켜 지우지 않고 이 수단의 의도만 닫는다. 암호문을 비운다. 지문은 같은 키를 가리키는
     * 수단을 찾으려고 남긴다.
     */
    fun keyDeleted() {
        check(status != MethodStatus.ACTIVE) { "ACTIVE 수단의 키는 지울 수 없습니다: methodId=$id" }
        billingKeyCiphertext = null
        keyDeletionNextAt = null
    }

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
            keyDeletionRequestedAt: Instant? = null,
            keyDeletionNextAt: Instant? = null,
            keyDeletionAttempts: Int = 0,
            keyDeletionManualReview: Boolean = false,
        ): PaymentMethod = PaymentMethod(
            id, subscriptionId, contractId, scope, payerUserId, methodVersion, providerCustomerKey,
            billingKeyCiphertext, billingKeyFingerprint, encryptionKeyVersion, status, consentVersion, consentedAt,
            maskedCard, createdAt, keyDeletionRequestedAt, keyDeletionNextAt, keyDeletionAttempts,
            keyDeletionManualReview,
        )
    }
}
