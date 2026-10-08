package com.heymoa.project.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.ProjectConceptSummary
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 프로젝트 개념 요약의 JPA 매핑이다. 규칙은 도메인 모델 [ProjectConceptSummary] 가 갖고, 여기는 열만 안다. */
@Entity
@Table(name = "project_concept_summaries")
class ProjectConceptSummaryEntity private constructor(
    @Id @Column(length = 13, updatable = false) val projectId: String,
) : AuditableJpaEntity() {
    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false)
    var status: ProjectConceptSummaryStatus = ProjectConceptSummaryStatus.NOT_REQUESTED
        protected set

    @Column(length = 13)
    var generationRequestId: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var generationErrorCode: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var generationUnavailableReason: String? = null
        protected set

    @Column(length = 13)
    var successRequestId: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var successResultVersion: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var successCriteria: String? = null
        protected set

    @Column
    var successDescriptionRevision: Long? = null
        protected set

    @Column
    var successApprovalVersion: Long? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값을 옮긴다. */
    fun reflect(summary: ProjectConceptSummary) {
        status = summary.status
        generationRequestId = summary.generationRequestId
        generationErrorCode = summary.generationErrorCode
        generationUnavailableReason = summary.generationUnavailableReason
        successRequestId = summary.successRequestId
        successResultVersion = summary.successResultVersion
        successCriteria = summary.successCriteria
        successDescriptionRevision = summary.successDescriptionRevision
        successApprovalVersion = summary.successApprovalVersion
    }

    fun toDomain(): ProjectConceptSummary = ProjectConceptSummary.restore(
        projectId = projectId,
        status = status,
        generationRequestId = generationRequestId,
        generationErrorCode = generationErrorCode,
        generationUnavailableReason = generationUnavailableReason,
        successRequestId = successRequestId,
        successResultVersion = successResultVersion,
        successCriteria = successCriteria,
        successDescriptionRevision = successDescriptionRevision,
        successApprovalVersion = successApprovalVersion,
    )

    companion object {
        fun from(summary: ProjectConceptSummary): ProjectConceptSummaryEntity =
            ProjectConceptSummaryEntity(summary.projectId).also { it.reflect(summary) }
    }
}
