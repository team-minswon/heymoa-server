package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.GrantStatus
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 녹음 권한 지급의 JPA 매핑이다. 바뀌는 것은 회수(상태·회수 시각)뿐이다. */
@Entity
@Table(name = "billing_entitlement_grants")
class EntitlementGrantEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val subscriptionId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val sourceKind: GrantSourceKind,
    @Column(length = EntitlementGrant.MAX_SOURCE_KEY_LENGTH, nullable = false, updatable = false)
    val sourceKey: String,
    @Column(length = 13, updatable = false)
    val sourcePaymentAttemptId: String?,
    @Column(nullable = false, updatable = false)
    val startsAt: Instant,
    @Column(nullable = false, updatable = false)
    val endsAt: Instant,
    /** null 이면 무제한(PAID 만). */
    @Column(updatable = false)
    val recordingAllowanceMs: Long?,
    @Column(length = 40, nullable = false, updatable = false)
    val policyVersion: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: GrantStatus = GrantStatus.ACTIVE
        protected set

    @Column
    var revokedAt: Instant? = null
        protected set

    fun reflect(model: EntitlementGrant) {
        status = model.status
        revokedAt = model.revokedAt
    }

    fun toDomain(): EntitlementGrant = EntitlementGrant.restore(
        id = requireNotNull(id) { "저장되지 않은 지급 엔티티는 도메인 모델로 옮길 수 없습니다" },
        subscriptionId = subscriptionId,
        sourceKind = sourceKind,
        sourceKey = sourceKey,
        sourcePaymentAttemptId = sourcePaymentAttemptId,
        startsAt = startsAt,
        endsAt = endsAt,
        recordingAllowanceMs = recordingAllowanceMs,
        policyVersion = policyVersion,
        status = status,
        revokedAt = revokedAt,
        createdAt = createdAt,
    )

    companion object {
        fun from(model: EntitlementGrant): EntitlementGrantEntity = EntitlementGrantEntity(
            subscriptionId = model.subscriptionId,
            sourceKind = model.sourceKind,
            sourceKey = model.sourceKey,
            sourcePaymentAttemptId = model.sourcePaymentAttemptId,
            startsAt = model.startsAt,
            endsAt = model.endsAt,
            recordingAllowanceMs = model.recordingAllowanceMs,
            policyVersion = model.policyVersion,
        ).apply { reflect(model) }
    }
}
