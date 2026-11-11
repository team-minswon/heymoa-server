package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.UsagePeriod
import com.heymoa.billing.domain.UsageSession
import com.heymoa.billing.domain.UsageSessionStatus
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 기간 잔고의 JPA 매핑이다. 처음 행은 `ON CONFLICT DO NOTHING` 네이티브가 넣어 `from` 이 없다. 바뀌는 것은 사용·예약 합계다. */
@Entity
@Table(name = "billing_usage_periods")
class UsagePeriodEntity protected constructor(
    @Id
    @Column(length = 13, nullable = false, updatable = false)
    val id: String,
    @Column(length = 13, nullable = false, updatable = false)
    val subscriptionId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val grantId: String,
    /** null = 무제한(PAID). */
    @Column(updatable = false)
    val allowanceSamples: Long?,
) : AuditableJpaEntity() {
    @Column(nullable = false)
    var usedSamples: Long = 0
        protected set

    @Column(nullable = false)
    var reservedSamples: Long = 0
        protected set

    fun reflect(model: UsagePeriod) {
        usedSamples = model.usedSamples
        reservedSamples = model.reservedSamples
    }

    fun toDomain(): UsagePeriod =
        UsagePeriod.restore(id, subscriptionId, grantId, allowanceSamples, usedSamples, reservedSamples)
}

/** 세션 사용 기록의 JPA 매핑이다. id 는 전사 세션 id(호출자가 정한다)이고 FK 가 없다. */
@Entity
@Table(name = "billing_usage_sessions")
class UsageSessionEntity private constructor(
    @Id
    @Column(length = 13, nullable = false, updatable = false)
    val sessionId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val usagePeriodId: String,
) : AuditableJpaEntity() {
    @Column(nullable = false)
    var reservedSamples: Long = 0
        protected set

    @Column(nullable = false)
    var countedSamples: Long = 0
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: UsageSessionStatus = UsageSessionStatus.RESERVED
        protected set

    fun reflect(model: UsageSession) {
        reservedSamples = model.reservedSamples
        countedSamples = model.countedSamples
        status = model.status
    }

    fun toDomain(): UsageSession = UsageSession.restore(
        sessionId,
        workspaceId,
        usagePeriodId,
        reservedSamples,
        countedSamples,
        status,
        createdAt,
    )

    companion object {
        fun from(model: UsageSession): UsageSessionEntity =
            UsageSessionEntity(model.sessionId, model.workspaceId, model.usagePeriodId).apply { reflect(model) }
    }
}
