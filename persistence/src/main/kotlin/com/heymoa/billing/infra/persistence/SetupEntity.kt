package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.PlanSnapshot
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.common.infra.persistence.AuditableJpaEntity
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

/** 카드 등록의 JPA 매핑이다. 동의 조건은 [agreementSnapshot] 이 정본이고 금액·버전·안내 열은 처음 저장할 때 그 값에서 한 번 쓴다. */
@Entity
@Table(name = "billing_setups")
class SetupEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val subscriptionId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val contractId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val actorUserId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val purpose: SetupPurpose,
    @Column(nullable = false, updatable = false)
    val stateDigest: ByteArray,
    @Column(updatable = false)
    val providerCustomerKey: String?,
    @Column(nullable = false, updatable = false)
    val expiresAt: Instant,
    @Column(nullable = false, updatable = false)
    val chargeGenerationSnapshot: Long,
    @Column(length = 40, nullable = false, updatable = false)
    val requestContractVersion: String,
    @Column(length = 40, nullable = false, updatable = false)
    val productVersion: String,
    @Column(length = 40, nullable = false, updatable = false)
    val agreementVersion: String,
    @Column(nullable = false, updatable = false)
    val amountKrw: Long,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val agreementSnapshot: PlanSnapshot,
    @Enumerated(EnumType.STRING)
    @Column(length = 40, updatable = false)
    val testPaymentNotice: TestPaymentNotice?,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 13)
    var purchaseCycleId: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 30, nullable = false)
    var status: SetupStatus = SetupStatus.CREATED
        protected set

    @Column
    var callbackFingerprint: ByteArray? = null
        protected set

    @Column
    var authKeyCiphertext: ByteArray? = null
        protected set

    @Column
    var authKeyRetainUntil: Instant? = null
        protected set

    @Column(length = 300)
    var issueIdempotencyKey: String? = null
        protected set

    @Column
    var firstDispatchedAt: Instant? = null
        protected set

    @Column
    var mutationRetryDeadline: Instant? = null
        protected set

    @Column(length = 13)
    var issuedMethodId: String? = null
        protected set

    @Column
    var issuedAt: Instant? = null
        protected set

    @Column(nullable = false)
    var claimGeneration: Long = 0
        protected set

    @Column
    var leaseUntil: Instant? = null
        protected set

    @Column
    var nextAttemptAt: Instant? = null
        protected set

    @Column(length = 64)
    var failureCode: String? = null
        protected set

    fun reflect(model: Setup) {
        purchaseCycleId = model.purchaseCycleId
        status = model.status
        callbackFingerprint = model.callbackFingerprint
        authKeyCiphertext = model.authKeyCiphertext
        authKeyRetainUntil = model.authKeyRetainUntil
        issueIdempotencyKey = model.issueIdempotencyKey
        firstDispatchedAt = model.firstDispatchedAt
        mutationRetryDeadline = model.mutationRetryDeadline
        issuedMethodId = model.issuedMethodId
        issuedAt = model.issuedAt
        claimGeneration = model.claimGeneration
        leaseUntil = model.leaseUntil
        nextAttemptAt = model.nextAttemptAt
        failureCode = model.failureCode
    }

    fun toDomain(): Setup = Setup.restore(
        id = requireNotNull(id) { "저장되지 않은 등록 엔티티는 도메인 모델로 옮길 수 없습니다" },
        subscriptionId = subscriptionId,
        contractId = contractId,
        actorUserId = actorUserId,
        purpose = purpose,
        stateDigest = stateDigest,
        providerCustomerKey = providerCustomerKey,
        expiresAt = expiresAt,
        chargeGenerationSnapshot = chargeGenerationSnapshot,
        requestContractVersion = requestContractVersion,
        plan = agreementSnapshot,
        purchaseCycleId = purchaseCycleId,
        status = status,
        callbackFingerprint = callbackFingerprint,
        authKeyCiphertext = authKeyCiphertext,
        authKeyRetainUntil = authKeyRetainUntil,
        issueIdempotencyKey = issueIdempotencyKey,
        firstDispatchedAt = firstDispatchedAt,
        mutationRetryDeadline = mutationRetryDeadline,
        issuedMethodId = issuedMethodId,
        issuedAt = issuedAt,
        claimGeneration = claimGeneration,
        leaseUntil = leaseUntil,
        nextAttemptAt = nextAttemptAt,
        failureCode = failureCode,
        createdAt = createdAt,
    )

    companion object {
        fun from(model: Setup): SetupEntity = SetupEntity(
            subscriptionId = model.subscriptionId,
            contractId = model.contractId,
            actorUserId = model.actorUserId,
            purpose = model.purpose,
            stateDigest = model.stateDigest,
            providerCustomerKey = model.providerCustomerKey,
            expiresAt = model.expiresAt,
            chargeGenerationSnapshot = model.chargeGenerationSnapshot,
            requestContractVersion = model.requestContractVersion,
            productVersion = model.plan.planCode,
            agreementVersion = model.plan.agreementVersion,
            amountKrw = model.plan.amountKrw,
            agreementSnapshot = model.plan,
            testPaymentNotice = model.plan.testPaymentNotice,
        ).apply { reflect(model) }
    }
}
