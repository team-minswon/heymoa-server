package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.PaymentMethod
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant

/** 결제 수단의 JPA 매핑이다. 빌링키는 암호문·지문 바이트만 오간다 — 원문 열이 없다. */
@Entity
@Table(name = "billing_payment_methods")
class PaymentMethodEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val subscriptionId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val contractId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val provider: BillingProvider,
    @Enumerated(EnumType.STRING)
    @Column(length = 10, nullable = false, updatable = false)
    val mode: BillingMode,
    @Column(length = 100, nullable = false, updatable = false)
    val merchantId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val payerUserId: String,
    @Column(nullable = false, updatable = false)
    val methodVersion: Long,
    @Column(updatable = false)
    val providerCustomerKey: String?,
    @Column(nullable = false, updatable = false)
    val billingKeyFingerprint: ByteArray,
    @Column(length = 40, nullable = false, updatable = false)
    val encryptionKeyVersion: String,
    @Column(length = 40, nullable = false, updatable = false)
    val consentVersion: String,
    @Column(nullable = false, updatable = false)
    val consentedAt: Instant,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", updatable = false)
    val maskedCardSnapshot: MaskedCard?,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column
    var billingKeyCiphertext: ByteArray? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: MethodStatus = MethodStatus.CANDIDATE
        protected set

    @Column
    var keyDeletionRequestedAt: Instant? = null
        protected set

    @Column
    var keyDeletionNextAt: Instant? = null
        protected set

    @Column(nullable = false)
    var keyDeletionAttempts: Int = 0
        protected set

    @Column(nullable = false)
    var keyDeletionManualReview: Boolean = false
        protected set

    fun reflect(model: PaymentMethod) {
        billingKeyCiphertext = model.billingKeyCiphertext
        status = model.status
        keyDeletionRequestedAt = model.keyDeletionRequestedAt
        keyDeletionNextAt = model.keyDeletionNextAt
        keyDeletionAttempts = model.keyDeletionAttempts
        keyDeletionManualReview = model.keyDeletionManualReview
    }

    fun toDomain(): PaymentMethod = PaymentMethod.restore(
        id = requireNotNull(id) { "저장되지 않은 수단 엔티티는 도메인 모델로 옮길 수 없습니다" },
        subscriptionId = subscriptionId,
        contractId = contractId,
        scope = ProviderScope(provider, mode, merchantId),
        payerUserId = payerUserId,
        methodVersion = methodVersion,
        providerCustomerKey = providerCustomerKey,
        billingKeyCiphertext = billingKeyCiphertext,
        billingKeyFingerprint = billingKeyFingerprint,
        encryptionKeyVersion = encryptionKeyVersion,
        status = status,
        consentVersion = consentVersion,
        consentedAt = consentedAt,
        maskedCard = maskedCardSnapshot,
        createdAt = createdAt,
        keyDeletionRequestedAt = keyDeletionRequestedAt,
        keyDeletionNextAt = keyDeletionNextAt,
        keyDeletionAttempts = keyDeletionAttempts,
        keyDeletionManualReview = keyDeletionManualReview,
    )

    companion object {
        fun from(model: PaymentMethod): PaymentMethodEntity = PaymentMethodEntity(
            subscriptionId = model.subscriptionId,
            contractId = model.contractId,
            provider = model.scope.provider,
            mode = model.scope.mode,
            merchantId = model.scope.merchantId,
            payerUserId = model.payerUserId,
            methodVersion = model.methodVersion,
            providerCustomerKey = model.providerCustomerKey,
            billingKeyFingerprint = model.billingKeyFingerprint,
            encryptionKeyVersion = model.encryptionKeyVersion,
            consentVersion = model.consentVersion,
            consentedAt = model.consentedAt,
            maskedCardSnapshot = model.maskedCard,
        ).apply { reflect(model) }
    }
}
