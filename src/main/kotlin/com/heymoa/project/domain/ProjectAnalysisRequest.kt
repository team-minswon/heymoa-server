package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

enum class ProjectAnalysisPurpose { COMPARISON, CONCEPT_SUMMARY }

@Entity
@Table(name = "project_analysis_requests")
class ProjectAnalysisRequest private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val requestedBy: String,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false, updatable = false) val purpose:
    ProjectAnalysisPurpose,
    @Column(nullable = false, updatable = false) val descriptionRevision: Long,
    @Column(nullable = false, updatable = false) val approvalVersion: Long,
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

    fun bindExecution(execution: ProjectAnalysisExecution) {
        if (execution.requestId != id || execution.projectId != projectId || execution.purpose != purpose ||
            execution.noteId != null || execution.previousRunId != null
        ) {
            throw ProjectKnowledgeConflictException()
        }
        val (runId, inputVersion) = execution.runId to execution.inputVersion
        if ((this.runId != null && this.runId != runId) ||
            (this.inputVersion != null && this.inputVersion != inputVersion)
        ) {
            throw ProjectKnowledgeConflictException()
        }
        this.runId = runId
        this.inputVersion = inputVersion
    }

    fun storeCallback(body: String) {
        check(callbackBody == null) { "수신 경계에서 중복 본문을 확인합니다." }
        callbackBody = body
    }

    companion object {
        fun create(
            id: String,
            projectId: String,
            requestedBy: String,
            purpose: ProjectAnalysisPurpose,
            descriptionRevision: Long,
            approvalVersion: Long,
            body: String,
        ) = ProjectAnalysisRequest(id, projectId, requestedBy, purpose, descriptionRevision, approvalVersion, body)
    }
}
