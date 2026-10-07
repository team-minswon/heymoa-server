package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

enum class ProjectAnalysisPurpose { CONCEPT_SUMMARY }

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

    /** 1분 스윕이 한도를 넘겼는데 콜백이 없는 행에 한 번 적는다. 기록이지 상태가 아니다 — 읽기 판정은 [expired] 를 그대로 쓴다. */
    var expiredAt: Instant? = null
        protected set

    /** 한도를 넘긴 뒤 수락한 콜백의 시각. [expiredAt] 과 둘 다 있으면 만료로 보였다가 되돌아간 요청이다. */
    var lateCallbackAt: Instant? = null
        protected set

    fun bindExecution(execution: ProjectAnalysisExecution) {
        if (execution.requestId != id || execution.projectId != projectId || execution.purpose != purpose) {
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

    /** 읽기 판정([ReadProjectConceptSummaryService])과 같은 식이다. 상한과 정확히 같은 시각은 아직 생성 중이다. */
    fun expired(timeout: Duration, now: Instant): Boolean = createdAt.plus(timeout).isBefore(now)

    /** [MeetingAnalysisRequest.recordLateCallback] 과 같다. */
    fun recordLateCallback(timeout: Duration, now: Instant): Boolean {
        if (expiredAt == null && !expired(timeout, now)) return false
        lateCallbackAt = now
        return true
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
