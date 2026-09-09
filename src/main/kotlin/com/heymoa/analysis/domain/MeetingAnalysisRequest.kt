package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "meeting_analysis_requests")
class MeetingAnalysisRequest private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val requestedBy: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val sourceSnapshot: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val requestBody: String,
) : AuditableEntity() {
    @Column(length = 13)
    var runId: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var inputVersion: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var callbackBody: String? = null
        protected set

    fun bindExecution(runId: String, inputVersion: String) {
        if ((this.runId != null && this.runId != runId) ||
            (this.inputVersion != null && this.inputVersion != inputVersion)
        ) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.EXECUTION_REBOUND)
        }
        this.runId = runId
        this.inputVersion = inputVersion
    }

    fun storeCallback(body: String) {
        check(callbackBody == null) { "종결 본문은 수신 경계에서 중복을 확인한 뒤 한 번 저장합니다." }
        callbackBody = body
    }

    companion object {
        fun create(id: String, noteId: String, requestedBy: String, source: String, body: String) =
            MeetingAnalysisRequest(id, noteId, requestedBy, source, body)
    }
}
