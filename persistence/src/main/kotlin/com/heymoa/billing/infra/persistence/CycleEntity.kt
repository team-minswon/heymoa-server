package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.PlanSnapshot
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

/** cycle 의 JPA 매핑이다. 금액·상품 열은 [planSnapshot] 에서 처음 저장할 때 한 번만 쓴다(금액·상태를 JSON 안에만 두지 않는다). */
@Entity
@Table(name = "billing_cycles")
class CycleEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val subscriptionId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val contractId: String,
    @Column(nullable = false, updatable = false)
    val cycleNumber: Long,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val kind: CycleKind,
    @Column(updatable = false)
    val scheduledPeriodStart: Instant?,
    @Column(updatable = false)
    val scheduledPeriodEnd: Instant?,
    @Column(nullable = false, updatable = false)
    val amountKrw: Long,
    @Column(length = 3, nullable = false, updatable = false)
    val currency: String,
    @Column(length = 40, nullable = false, updatable = false)
    val planCode: String,
    @Column(length = 40, nullable = false, updatable = false)
    val policyVersion: String,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val planSnapshot: PlanSnapshot,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: CycleStatus = CycleStatus.OPEN
        protected set

    @Column
    var periodStart: Instant? = null
        protected set

    @Column
    var periodEnd: Instant? = null
        protected set

    fun reflect(model: Cycle) {
        status = model.status
        periodStart = model.period?.start
        periodEnd = model.period?.end
    }

    fun toDomain(): Cycle {
        val scheduledStart = scheduledPeriodStart
        val scheduledEnd = scheduledPeriodEnd
        val start = periodStart
        val end = periodEnd
        return Cycle.restore(
            id = requireNotNull(id) { "저장되지 않은 cycle 엔티티는 도메인 모델로 옮길 수 없습니다" },
            subscriptionId = subscriptionId,
            contractId = contractId,
            cycleNumber = cycleNumber,
            kind = kind,
            status = status,
            scheduledPeriod = if (scheduledStart != null && scheduledEnd != null) {
                BillingPeriod(scheduledStart, scheduledEnd)
            } else {
                null
            },
            period = if (start != null && end != null) BillingPeriod(start, end) else null,
            planSnapshot = planSnapshot,
            createdAt = createdAt,
        )
    }

    companion object {
        fun from(model: Cycle): CycleEntity = CycleEntity(
            subscriptionId = model.subscriptionId,
            contractId = model.contractId,
            cycleNumber = model.cycleNumber,
            kind = model.kind,
            scheduledPeriodStart = model.scheduledPeriod?.start,
            scheduledPeriodEnd = model.scheduledPeriod?.end,
            amountKrw = model.planSnapshot.amountKrw,
            currency = model.planSnapshot.currency,
            planCode = model.planSnapshot.planCode,
            policyVersion = model.planSnapshot.policyVersion,
            planSnapshot = model.planSnapshot,
        ).apply { reflect(model) }
    }
}
