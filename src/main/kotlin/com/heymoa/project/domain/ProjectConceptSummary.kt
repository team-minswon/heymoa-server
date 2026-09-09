package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

enum class ProjectConceptSummaryStatus { NOT_REQUESTED, GENERATING, SUCCEEDED, UNAVAILABLE, FAILED }

@Entity
@Table(name = "project_concept_summaries")
class ProjectConceptSummary private constructor(@Id @Column(length = 13, updatable = false) val projectId: String) :
    AuditableEntity() {
    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false)
    var status: ProjectConceptSummaryStatus = ProjectConceptSummaryStatus.NOT_REQUESTED
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    var generation: ProjectSummaryGeneration? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    var lastSuccess: ProjectSummarySuccess? = null
        protected set

    fun begin(request: ProjectSummaryGeneration) {
        if (generation?.requestId == request.requestId) {
            if (generation?.descriptionRevision != request.descriptionRevision ||
                generation?.approvalVersion != request.approvalVersion
            ) {
                throw ProjectKnowledgeConflictException()
            }
            return
        }
        require(request.descriptionRevision >= 0 && request.approvalVersion >= 0)
        require(request.errorCode == null && request.unavailableReason == null)
        generation = request
        status = ProjectConceptSummaryStatus.GENERATING
    }

    fun succeed(result: ProjectSummarySuccess) {
        val active = generation ?: return
        if (active.requestId != result.requestId) return
        if (status != ProjectConceptSummaryStatus.GENERATING) {
            if (status == ProjectConceptSummaryStatus.SUCCEEDED && lastSuccess == result) return
            throw ProjectKnowledgeConflictException()
        }
        if (active.descriptionRevision != result.descriptionRevision ||
            active.approvalVersion != result.approvalVersion
        ) {
            throw ProjectKnowledgeConflictException()
        }
        require(result.summary.statements.isNotEmpty() && result.summary.unavailableReason == null)
        lastSuccess = result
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
                    succeed(
                        ProjectSummarySuccess(
                            request.id,
                            requireNotNull(request.runId),
                            requireNotNull(request.inputVersion),
                            completion.resultVersion,
                            request.descriptionRevision,
                            request.approvalVersion,
                            completion.content,
                        ),
                    )
                }
            }
        }
    }

    private fun finishWithoutResult(requestId: String, errorCode: String?, reason: String?) {
        val active = generation ?: return
        if (active.requestId != requestId) return
        require((errorCode?.isNotBlank() == true) xor (reason?.isNotBlank() == true))
        val next = when (errorCode) {
            null -> ProjectConceptSummaryStatus.UNAVAILABLE
            else -> ProjectConceptSummaryStatus.FAILED
        }
        val ended = active.copy(errorCode = errorCode, unavailableReason = reason)
        if (status != ProjectConceptSummaryStatus.GENERATING) {
            if (status == next && generation == ended) return
            throw ProjectKnowledgeConflictException()
        }
        generation = ended
        status = next
    }

    companion object {
        fun create(projectId: String) = ProjectConceptSummary(projectId)
    }
}
