package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

enum class ProjectConceptSummaryStatus { NOT_REQUESTED, GENERATING, SUCCEEDED, UNAVAILABLE, FAILED }

@Entity
@Table(name = "project_concept_summaries")
class ProjectConceptSummary private constructor(@Id @Column(length = 13, updatable = false) val projectId: String) :
    AuditableEntity() {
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

    fun begin(requestId: String) {
        if (generationRequestId == requestId) return
        generationRequestId = requestId
        generationErrorCode = null
        generationUnavailableReason = null
        status = ProjectConceptSummaryStatus.GENERATING
    }

    fun succeed(requestId: String, resultVersion: String, criteria: String) {
        if (generationRequestId != requestId) return
        if (status != ProjectConceptSummaryStatus.GENERATING) {
            if (status == ProjectConceptSummaryStatus.SUCCEEDED && successRequestId == requestId &&
                successResultVersion == resultVersion
            ) {
                return
            }
            throw ProjectKnowledgeConflictException()
        }
        require(criteria.isNotBlank())
        successRequestId = requestId
        successResultVersion = resultVersion
        successCriteria = criteria
        status = ProjectConceptSummaryStatus.SUCCEEDED
    }

    fun fail(requestId: String, errorCode: String) = finishWithoutResult(requestId, errorCode, null)

    fun unavailable(requestId: String, reason: String) = finishWithoutResult(requestId, null, reason)

    fun finish(request: ProjectAnalysisRequest, completion: ProjectSummaryCompletion) {
        when (completion) {
            is ProjectSummaryCompletion.Failed -> fail(request.id, completion.code)

            is ProjectSummaryCompletion.Succeeded -> {
                val reason = completion.content.unavailableReason
                if (reason != null) {
                    unavailable(request.id, reason)
                } else {
                    require(completion.content.statements.isNotEmpty())
                    succeed(request.id, completion.resultVersion, completion.content.criteria)
                }
            }
        }
    }

    private fun finishWithoutResult(requestId: String, errorCode: String?, reason: String?) {
        if (generationRequestId != requestId) return
        require((errorCode?.isNotBlank() == true) xor (reason?.isNotBlank() == true))
        val next = when (errorCode) {
            null -> ProjectConceptSummaryStatus.UNAVAILABLE
            else -> ProjectConceptSummaryStatus.FAILED
        }
        if (status != ProjectConceptSummaryStatus.GENERATING) {
            if (status == next && generationErrorCode == errorCode && generationUnavailableReason == reason) return
            throw ProjectKnowledgeConflictException()
        }
        generationErrorCode = errorCode
        generationUnavailableReason = reason
        status = next
    }

    companion object {
        fun create(projectId: String) = ProjectConceptSummary(projectId)
    }
}
