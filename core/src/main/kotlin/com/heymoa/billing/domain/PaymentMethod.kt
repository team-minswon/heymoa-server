package com.heymoa.billing.domain

import java.time.Instant

class PaymentMethod private constructor(
    val id: String?,
    val subscriptionId: String,
    val contractId: String,
    val scope: ProviderScope,
    val payerUserId: String,
    val methodVersion: Long,
    billingKeyCiphertext: ByteArray?,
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

    var billingKeyCiphertext: ByteArray? = billingKeyCiphertext
        private set

    var keyDeletionRequestedAt: Instant? = keyDeletionRequestedAt
        private set

    var keyDeletionNextAt: Instant? = keyDeletionNextAt
        private set

    var keyDeletionAttempts: Int = keyDeletionAttempts
        private set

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

    fun requestKeyDeletion(at: Instant) {
        if (keyDeletionRequestedAt != null || billingKeyCiphertext == null) return
        if (status == MethodStatus.ACTIVE) revoke()
        keyDeletionRequestedAt = at
        keyDeletionNextAt = at
    }

    fun postponeKeyDeletion(next: Instant, sent: Boolean) {
        check(keyDeletionPending) { "삭제 대기 중인 수단이 아닙니다: methodId=$id" }
        keyDeletionNextAt = next
        if (sent) keyDeletionAttempts++
    }

    fun haltKeyDeletion() {
        check(keyDeletionPending) { "삭제 대기 중인 수단이 아닙니다: methodId=$id" }
        keyDeletionManualReview = true
        keyDeletionNextAt = null
    }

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
            billingKeyCiphertext: ByteArray,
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
            billingKeyCiphertext = billingKeyCiphertext,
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
            billingKeyCiphertext: ByteArray?,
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
            id, subscriptionId, contractId, scope, payerUserId, methodVersion,
            billingKeyCiphertext, status, consentVersion, consentedAt,
            maskedCard, createdAt, keyDeletionRequestedAt, keyDeletionNextAt, keyDeletionAttempts,
            keyDeletionManualReview,
        )
    }
}
