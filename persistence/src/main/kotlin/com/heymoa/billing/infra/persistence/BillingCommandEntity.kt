package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.BillingCommand
import com.heymoa.billing.domain.BillingCommandStatus
import com.heymoa.billing.domain.BillingOperation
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
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: BillingCommandStatus = BillingCommandStatus.PROCESSING
        protected set

    @Column(length = 40)
    var resultKind: String? = null
        protected set

    @Column(length = 13)
    var resultId: String? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    var responseSnapshot: Map<String, Any?>? = null
        protected set

    @Column
    var completedAt: Instant? = null
        protected set

    fun reflect(model: BillingCommand) {
        status = model.status
        resultKind = model.resultKind
        resultId = model.resultId
        responseSnapshot = model.responseSnapshot
        completedAt = model.completedAt
    }

    fun toDomain(): BillingCommand = BillingCommand.restore(
        id = requireNotNull(id) { "저장되지 않은 명령 엔티티는 도메인 모델로 옮길 수 없습니다" },
        subscriptionId = subscriptionId,
        actorUserId = actorUserId,
        operation = operation,
        requestKey = requestKey,
        requestFingerprint = requestFingerprint,
        status = status,
        resultKind = resultKind,
        resultId = resultId,
        responseSnapshot = responseSnapshot,
        completedAt = completedAt,
        createdAt = createdAt,
    )

    companion object {
        fun from(model: BillingCommand): BillingCommandEntity = BillingCommandEntity(
            model.subscriptionId,
            model.actorUserId,
            model.operation,
            model.requestKey,
            model.requestFingerprint,
        ).apply { reflect(model) }
    }
}
