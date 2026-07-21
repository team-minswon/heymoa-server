package com.heymoa.analysis.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "analysis_jobs")
class AnalysisJob private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: AnalysisJobStatus = AnalysisJobStatus.PENDING
        protected set

    @Column(columnDefinition = "TEXT")
    var overview: String? = null
        protected set

    @Column(name = "action_items", columnDefinition = "TEXT")
    var actionItems: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var insights: String? = null
        protected set

    @Column(name = "error_code", length = 50)
    var errorCode: String? = null
        protected set

    @Column(name = "error_message", columnDefinition = "TEXT")
    var errorMessage: String? = null
        protected set

    init {
        require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
    }

    fun markRunning() {
        require(status == AnalysisJobStatus.PENDING) { "PENDING 잡만 RUNNING으로 전이할 수 있습니다." }
        status = AnalysisJobStatus.RUNNING
    }

    fun markSucceeded(overview: String, actionItems: String, insights: String) {
        if (isTerminal()) return
        this.overview = overview
        this.actionItems = actionItems
        this.insights = insights
        status = AnalysisJobStatus.SUCCEEDED
    }

    fun markFailed(code: String, message: String) {
        if (isTerminal()) return
        errorCode = code
        errorMessage = message
        status = AnalysisJobStatus.FAILED
    }

    private fun isTerminal(): Boolean =
        status == AnalysisJobStatus.SUCCEEDED || status == AnalysisJobStatus.FAILED

    companion object {
        fun create(noteId: String): AnalysisJob = AnalysisJob(noteId)
    }
}
