package com.realillust.analysis.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "analysis_usage_reservations")
class AnalysisUsageReservation(
    @Column(name = "analysis_id", nullable = false, unique = true)
    val analysisId: Long,

    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(nullable = false, length = 7)
    val period: String,

    @Column(nullable = false)
    val units: Int,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    var status: AnalysisUsageReservationStatus,

    @Column(name = "reserved_at", nullable = false)
    val reservedAt: Instant,

    @Column(name = "committed_at")
    var committedAt: Instant? = null,

    @Column(name = "released_at")
    var releasedAt: Instant? = null,

    @Column(name = "expires_at", nullable = false)
    val expiresAt: Instant,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun commit(now: Instant) {
        status = AnalysisUsageReservationStatus.COMMITTED
        committedAt = now
    }

    fun release(now: Instant) {
        status = AnalysisUsageReservationStatus.RELEASED
        releasedAt = now
    }

    fun expire(now: Instant) {
        status = AnalysisUsageReservationStatus.EXPIRED
        releasedAt = now
    }
}
