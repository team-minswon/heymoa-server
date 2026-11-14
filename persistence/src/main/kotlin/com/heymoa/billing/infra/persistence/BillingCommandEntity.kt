package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.BillingCommand
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 명령 기록은 한 번 쓰고 바뀌지 않는다. */
@Entity
@Table(name = "billing_commands")
class BillingCommandEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val subscriptionId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val actorUserId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 40, nullable = false, updatable = false)
    val operation: BillingOperation,
    @Column(length = BillingCommand.MAX_REQUEST_KEY_LENGTH, nullable = false, updatable = false)
    val requestKey: String,
    @Column(nullable = false, updatable = false)
    val requestFingerprint: ByteArray,
    @Column(length = 13, nullable = false, updatable = false)
    val resultId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    fun toDomain(): BillingCommand = BillingCommand.restore(
        id = requireNotNull(id) { "저장되지 않은 명령 엔티티는 도메인 모델로 옮길 수 없습니다" },
        subscriptionId = subscriptionId,
        actorUserId = actorUserId,
        operation = operation,
        requestKey = requestKey,
        requestFingerprint = requestFingerprint,
        resultId = resultId,
        createdAt = createdAt,
    )

    companion object {
        fun from(model: BillingCommand): BillingCommandEntity = BillingCommandEntity(
            model.subscriptionId,
            model.actorUserId,
            model.operation,
            model.requestKey,
            model.requestFingerprint,
            model.resultId,
        )
    }
}
