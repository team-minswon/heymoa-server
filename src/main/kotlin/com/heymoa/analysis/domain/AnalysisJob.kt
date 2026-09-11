package com.heymoa.analysis.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.tsid.TSID
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 구형 분석 잡. 새로 만들지 않고 구형 노트의 결과 표시와 대상 아님 판정만 읽는다. */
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

    @Column(name = "error_code", length = 50)
    var errorCode: String? = null
        protected set

    @Column(name = "error_message", columnDefinition = "TEXT")
    var errorMessage: String? = null
        protected set

    init {
        require(TSID.isValid(noteId)) { "노트 ID는 13자리여야 합니다." }
    }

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
        fun create(noteId: String): AnalysisJob = AnalysisJob(noteId)
    }
}
