package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "analysis_jobs")
class AnalysisJobEntity private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: AnalysisJobStatus = AnalysisJobStatus.PENDING
        protected set

    @Column(name = "error_code", length = 50)
    var errorCode: String? = null
        protected set

    @Column(name = "error_message", columnDefinition = "TEXT")
    var errorMessage: String? = null
        protected set

    fun markRunning() {
        status = AnalysisJobStatus.RUNNING
    }

    fun markSucceeded() {
        status = AnalysisJobStatus.SUCCEEDED
    }

    fun markFailed(code: String, message: String) {
        errorCode = code
        errorMessage = message
        status = AnalysisJobStatus.FAILED
    }

    companion object {
        fun create(noteId: String): AnalysisJobEntity = AnalysisJobEntity(noteId)
    }
}
