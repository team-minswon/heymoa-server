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
@Table(name = "analysis_jobs")
class AnalysisJob(
    @Column(name = "analysis_id", nullable = false, unique = true)
    val analysisId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    var status: AnalysisJobStatus,

    @Column(nullable = false)
    var attempts: Int,

    @Column(name = "available_at", nullable = false)
    var availableAt: Instant,

    @Column(name = "locked_at")
    var lockedAt: Instant? = null,

    @Column(name = "locked_by", length = 128)
    var lockedBy: String? = null,

    @Column(name = "last_error_code", length = 64)
    var lastErrorCode: String? = null,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun markProcessing(now: Instant, workerId: String) {
        status = AnalysisJobStatus.PROCESSING
        attempts += 1
        lockedAt = now
        lockedBy = workerId
    }

    fun markSucceeded() {
        status = AnalysisJobStatus.SUCCEEDED
        lockedAt = null
        lockedBy = null
        lastErrorCode = null
    }

    fun markAvailableForRetry(availableAt: Instant, errorCode: String) {
        status = AnalysisJobStatus.AVAILABLE
        this.availableAt = availableAt
        lockedAt = null
        lockedBy = null
        lastErrorCode = errorCode
    }

    fun markFailed(errorCode: String) {
        status = AnalysisJobStatus.FAILED
        lockedAt = null
        lockedBy = null
        lastErrorCode = errorCode
    }

    fun markExpired(errorCode: String = "ANALYSIS_JOB_EXPIRED") {
        status = AnalysisJobStatus.EXPIRED
        lockedAt = null
        lockedBy = null
        lastErrorCode = errorCode
    }
}
