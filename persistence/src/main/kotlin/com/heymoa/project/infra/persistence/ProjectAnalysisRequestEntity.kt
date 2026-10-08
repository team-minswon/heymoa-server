package com.heymoa.project.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 프로젝트 분석 요청의 JPA 매핑이다. 규칙은 도메인 모델 [ProjectAnalysisRequest] 가 갖고, 여기는 열만 안다. */
@Entity
@Table(name = "project_analysis_requests")
class ProjectAnalysisRequestEntity private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val requestedBy: String,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false, updatable = false)
    val purpose: ProjectAnalysisPurpose,
    @Column(nullable = false, updatable = false) val descriptionRevision: Long,
    @Column(nullable = false, updatable = false) val approvalVersion: Long,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val requestBody: String,
) : AuditableJpaEntity() {
    @Column(length = 13)
    var runId: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var inputVersion: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var callbackBody: String? = null
        protected set

    /** 만료 스윕의 조건부 UPDATE(`markExpired`)만 쓴다. 모델의 [reflect] 는 건드리지 않는다. */
    var expiredAt: Instant? = null
        protected set

    var lateCallbackAt: Instant? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. `updatable = false` 인 열과 [expiredAt] 은 건드리지 않는다. */
    fun reflect(request: ProjectAnalysisRequest) {
        runId = request.runId
        inputVersion = request.inputVersion
        callbackBody = request.callbackBody
        lateCallbackAt = request.lateCallbackAt
    }

    fun toDomain(): ProjectAnalysisRequest = ProjectAnalysisRequest.restore(
        id = id,
        projectId = projectId,
        requestedBy = requestedBy,
        purpose = purpose,
        descriptionRevision = descriptionRevision,
        approvalVersion = approvalVersion,
        requestBody = requestBody,
        runId = runId,
        inputVersion = inputVersion,
        callbackBody = callbackBody,
        expiredAt = expiredAt,
        lateCallbackAt = lateCallbackAt,
        createdAt = createdAt,
    )

    companion object {
        fun from(request: ProjectAnalysisRequest): ProjectAnalysisRequestEntity = ProjectAnalysisRequestEntity(
            request.id,
            request.projectId,
            request.requestedBy,
            request.purpose,
            request.descriptionRevision,
            request.approvalVersion,
            request.requestBody,
        ).also { it.reflect(request) }
    }
}
