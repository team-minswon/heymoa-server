package com.heymoa.project.domain

import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import java.time.Duration
import java.time.Instant

enum class ProjectAnalysisPurpose { CONCEPT_SUMMARY }

/**
 * 프로젝트 분석 요청. JPA 를 모르는 도메인 모델이고 매핑은 영속 모듈의 `ProjectAnalysisRequestEntity` 가 한다(APP-991).
 * id 는 부르는 쪽이 정한다. 변경 감지로 저장되지 않으니 바꾼 서비스가 `save` 를 명시한다. [createdAt] 은 저장 전
 * `Instant.EPOCH` 다(감사 기반 클래스가 그랬듯).
 */
class ProjectAnalysisRequest private constructor(
    val id: String,
    val projectId: String,
    val requestedBy: String,
    val purpose: ProjectAnalysisPurpose,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val requestBody: String,
    runId: String?,
    inputVersion: String?,
    callbackBody: String?,
    /** 만료 스윕의 조건부 UPDATE 만 쓴다. 모델은 읽기만 하고 저장 때 덮지 않는다. */
    val expiredAt: Instant?,
    lateCallbackAt: Instant?,
    val createdAt: Instant,
) {
    var runId: String? = runId
        private set

    var inputVersion: String? = inputVersion
        private set

    var callbackBody: String? = callbackBody
        private set

    /** 한도를 넘긴 뒤 수락한 콜백의 시각. [expiredAt] 과 둘 다 있으면 만료로 보였다가 되돌아간 요청이다. */
    var lateCallbackAt: Instant? = lateCallbackAt
        private set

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
        ) = ProjectAnalysisRequest(
            id, projectId, requestedBy, purpose, descriptionRevision, approvalVersion, body,
            runId = null, inputVersion = null, callbackBody = null, expiredAt = null, lateCallbackAt = null,
            createdAt = Instant.EPOCH,
        )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            projectId: String,
            requestedBy: String,
            purpose: ProjectAnalysisPurpose,
            descriptionRevision: Long,
            approvalVersion: Long,
            requestBody: String,
            runId: String?,
            inputVersion: String?,
            callbackBody: String?,
            expiredAt: Instant?,
            lateCallbackAt: Instant?,
            createdAt: Instant,
        ) = ProjectAnalysisRequest(
            id, projectId, requestedBy, purpose, descriptionRevision, approvalVersion, requestBody,
            runId, inputVersion, callbackBody, expiredAt, lateCallbackAt, createdAt,
        )
    }
}
