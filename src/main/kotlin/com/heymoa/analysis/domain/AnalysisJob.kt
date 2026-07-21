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

    @Column(name = "retried_by_watchdog", nullable = false)
    var retriedByWatchdog: Boolean = false
        protected set

    init {
        require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
    }

    // 멱등: 종료(SUCCEEDED/FAILED) 상태면 no-op(콜백이 이미 완결). 그 외에는 RUNNING.
    // 워치독↔유저/콜백 재디스패치 경합에서 markRunning이 완결된 잡을 되돌리지 않게 한다.
    fun markRunning() {
        if (!isTerminal()) status = AnalysisJobStatus.RUNNING
    }

    fun markWatchdogRetried() {
        retriedByWatchdog = true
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

    fun isTerminal(): Boolean = status == AnalysisJobStatus.SUCCEEDED || status == AnalysisJobStatus.FAILED

    companion object {
        fun create(noteId: String): AnalysisJob = AnalysisJob(noteId)
    }
}
