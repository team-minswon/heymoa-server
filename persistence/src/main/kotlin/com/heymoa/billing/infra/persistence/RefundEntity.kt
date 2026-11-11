package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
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

/** 환불의 JPA 매핑이다. 원 승인·scope·금액·origin·멱등키는 만든 뒤 불변이라 `updatable = false` 다. */
@Entity
@Table(name = "billing_refunds")
class RefundEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val subscriptionId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val contractId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val paymentAttemptId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val provider: BillingProvider,
    @Enumerated(EnumType.STRING)
    @Column(length = 10, nullable = false, updatable = false)
    val mode: BillingMode,
    @Column(length = 100, nullable = false, updatable = false)
    val merchantId: String,
    @Column(nullable = false, updatable = false)
    val amountKrw: Long,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val origin: RefundOrigin,
    @Column(length = PaymentAttempt.MAX_IDEMPOTENCY_KEY_LENGTH, updatable = false)
    val idempotencyKey: String?,
    @Column(length = 100, nullable = false, updatable = false)
    val reasonCode: String,
    @Column(length = 13, updatable = false)
    val requestedByUserId: String?,
    @Column(length = 40, nullable = false, updatable = false)
    val requestContractVersion: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: RefundStatus = RefundStatus.PENDING
        protected set

    @Column
    var remoteTransactionKey: String? = null
        protected set

    @Column(nullable = false)
    var claimGeneration: Long = 0
        protected set

    @Column
    var firstDispatchedAt: Instant? = null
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

    @Column
    var completedAt: Instant? = null
        protected set

    @Column(nullable = false)
    var requiresManualReview: Boolean = false
        protected set

    @Column(length = 100)
    var errorCode: String? = null
        protected set

    fun reflect(model: Refund) {
        status = model.status
        remoteTransactionKey = model.remoteTransactionKey
        claimGeneration = model.claimGeneration
        firstDispatchedAt = model.firstDispatchedAt
        mutationRetryDeadline = model.mutationRetryDeadline
        nextAttemptAt = model.nextAttemptAt
        leaseUntil = model.leaseUntil
        completedAt = model.completedAt
        requiresManualReview = model.requiresManualReview
        errorCode = model.errorCode
    }

    fun toDomain(): Refund = Refund.restore(
        id = requireNotNull(id) { "저장되지 않은 환불 엔티티는 도메인 모델로 옮길 수 없습니다" },
        subscriptionId = subscriptionId,
        contractId = contractId,
        paymentAttemptId = paymentAttemptId,
        scope = ProviderScope(provider, mode, merchantId),
        amountKrw = amountKrw,
        origin = origin,
        idempotencyKey = idempotencyKey,
        reasonCode = reasonCode,
        requestedByUserId = requestedByUserId,
        requestContractVersion = requestContractVersion,
        status = status,
        remoteTransactionKey = remoteTransactionKey,
        claimGeneration = claimGeneration,
        firstDispatchedAt = firstDispatchedAt,
        mutationRetryDeadline = mutationRetryDeadline,
        nextAttemptAt = nextAttemptAt,
        leaseUntil = leaseUntil,
        completedAt = completedAt,
        requiresManualReview = requiresManualReview,
        errorCode = errorCode,
        createdAt = createdAt,
    )

    companion object {
        fun from(model: Refund): RefundEntity = RefundEntity(
            subscriptionId = model.subscriptionId,
            contractId = model.contractId,
            paymentAttemptId = model.paymentAttemptId,
            provider = model.scope.provider,
            mode = model.scope.mode,
            merchantId = model.scope.merchantId,
            amountKrw = model.amountKrw,
            origin = model.origin,
            idempotencyKey = model.idempotencyKey,
            reasonCode = model.reasonCode,
            requestedByUserId = model.requestedByUserId,
            requestContractVersion = model.requestContractVersion,
        ).apply { reflect(model) }
    }
}
