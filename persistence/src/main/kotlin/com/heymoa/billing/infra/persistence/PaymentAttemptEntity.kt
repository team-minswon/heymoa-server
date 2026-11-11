package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.PaymentAttempt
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
import java.time.Instant

/**
 * 승인 시도의 JPA 매핑이다. 첫 전송 뒤 불변인 값(금액·orderId·수단 버전·customerKey·멱등키·scope)은 `updatable = false` 다 —
 * DB CHECK 는 과거 값과 비교하지 못하므로 매핑이 덮어쓰기를 막는다.
 */
@Entity
@Table(name = "billing_payment_attempts")
class PaymentAttemptEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val subscriptionId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val cycleId: String,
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
    val paymentMethodId: String,
    @Column(nullable = false, updatable = false)
    val methodVersion: Long,
    @Column(updatable = false)
    val providerCustomerKey: String?,
    @Column(nullable = false, updatable = false)
    val attemptNumber: Int,
    @Column(length = PaymentAttempt.MAX_ORDER_ID_LENGTH, nullable = false, updatable = false)
    val orderId: String,
    @Column(length = PaymentAttempt.MAX_IDEMPOTENCY_KEY_LENGTH, nullable = false, updatable = false)
    val idempotencyKey: String,
    @Column(nullable = false, updatable = false)
    val amountKrw: Long,
    @Column(length = 3, nullable = false, updatable = false)
    val currency: String,
    @Column(length = 100, nullable = false, updatable = false)
    val orderName: String,
    @Column(nullable = false, updatable = false)
    val chargeGenerationSnapshot: Long,
    @Column(length = 40, nullable = false, updatable = false)
    val requestContractVersion: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: AttemptStatus = AttemptStatus.PENDING
        protected set

    @Column
    var paymentKey: String? = null
        protected set

    @Column(nullable = false)
    var claimGeneration: Long = 0
        protected set

    @Column
    var firstDispatchedAt: Instant? = null
        protected set

    @Column
    var completedAt: Instant? = null
        protected set

    @Column
    var mutationRetryDeadline: Instant? = null
        protected set

    @Column
    var nextAttemptAt: Instant? = null
        protected set

    @Column
    var leaseUntil: Instant? = null
        protected set

    @Column(nullable = false)
    var requiresManualReview: Boolean = false
        protected set

    @Column(length = 100)
    var errorCode: String? = null
        protected set

    fun reflect(model: PaymentAttempt) {
        status = model.status
        paymentKey = model.paymentKey
        claimGeneration = model.claimGeneration
        firstDispatchedAt = model.firstDispatchedAt
        completedAt = model.completedAt
        mutationRetryDeadline = model.mutationRetryDeadline
        nextAttemptAt = model.nextAttemptAt
        leaseUntil = model.leaseUntil
        requiresManualReview = model.requiresManualReview
        errorCode = model.errorCode
    }

    fun toDomain(): PaymentAttempt = PaymentAttempt.restore(
        id = requireNotNull(id) { "저장되지 않은 승인 시도 엔티티는 도메인 모델로 옮길 수 없습니다" },
        subscriptionId = subscriptionId,
        cycleId = cycleId,
        contractId = contractId,
        scope = ProviderScope(provider, mode, merchantId),
        paymentMethodId = paymentMethodId,
        methodVersion = methodVersion,
        providerCustomerKey = providerCustomerKey,
        attemptNumber = attemptNumber,
        orderId = orderId,
        idempotencyKey = idempotencyKey,
        amountKrw = amountKrw,
        currency = currency,
        orderName = orderName,
        chargeGenerationSnapshot = chargeGenerationSnapshot,
        requestContractVersion = requestContractVersion,
        status = status,
        paymentKey = paymentKey,
        claimGeneration = claimGeneration,
        firstDispatchedAt = firstDispatchedAt,
        completedAt = completedAt,
        mutationRetryDeadline = mutationRetryDeadline,
        nextAttemptAt = nextAttemptAt,
        leaseUntil = leaseUntil,
        requiresManualReview = requiresManualReview,
        errorCode = errorCode,
        createdAt = createdAt,
    )

    companion object {
        fun from(model: PaymentAttempt): PaymentAttemptEntity = PaymentAttemptEntity(
            subscriptionId = model.subscriptionId,
            cycleId = model.cycleId,
            contractId = model.contractId,
            provider = model.scope.provider,
            mode = model.scope.mode,
            merchantId = model.scope.merchantId,
            paymentMethodId = model.paymentMethodId,
            methodVersion = model.methodVersion,
            providerCustomerKey = model.providerCustomerKey,
            attemptNumber = model.attemptNumber,
            orderId = model.orderId,
            idempotencyKey = model.idempotencyKey,
            amountKrw = model.amountKrw,
            currency = model.currency,
            orderName = model.orderName,
            chargeGenerationSnapshot = model.chargeGenerationSnapshot,
            requestContractVersion = model.requestContractVersion,
        ).apply { reflect(model) }
    }
}
