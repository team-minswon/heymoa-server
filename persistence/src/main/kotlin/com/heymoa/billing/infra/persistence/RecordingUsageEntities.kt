package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.UsagePeriod
import com.heymoa.billing.domain.UsageSession
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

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
    @Column(updatable = false)
    val allowanceSamples: Long?,
) : AuditableJpaEntity() {
    @Column(nullable = false)
    var usedSamples: Long = 0
        protected set

    fun reflect(model: UsagePeriod) {
        usedSamples = model.usedSamples
    }

    fun toDomain(): UsagePeriod = UsagePeriod.restore(id, subscriptionId, grantId, allowanceSamples, usedSamples)
}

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
    var countedSamples: Long = 0
        protected set

    fun reflect(model: UsageSession) {
        countedSamples = model.countedSamples
    }

    fun toDomain(): UsageSession =
        UsageSession.restore(sessionId, workspaceId, usagePeriodId, countedSamples, createdAt)

    companion object {
        fun from(model: UsageSession): UsageSessionEntity =
            UsageSessionEntity(model.sessionId, model.workspaceId, model.usagePeriodId).apply { reflect(model) }
    }
}
