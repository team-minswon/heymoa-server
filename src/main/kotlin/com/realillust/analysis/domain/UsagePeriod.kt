package com.realillust.analysis.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

@Entity
@Table(
    name = "usage_periods",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_usage_periods_organization_period",
            columnNames = ["organization_id", "period_start", "period_end"],
        ),
    ],
)
class UsagePeriod(
    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(name = "period_start", nullable = false)
    val periodStart: Instant,

    @Column(name = "period_end", nullable = false)
    val periodEnd: Instant,

    @Column(name = "limit_count", nullable = false)
    val limitCount: Int,

    @Column(name = "used_count", nullable = false)
    var usedCount: Int = 0,

    @Column(name = "reserved_count", nullable = false)
    var reservedCount: Int = 0,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
