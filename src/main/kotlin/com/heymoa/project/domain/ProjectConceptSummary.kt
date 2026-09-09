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

data class ProjectSummaryGeneration(
    val requestId: String,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val errorCode: String? = null,
    val unavailableReason: String? = null,
)

data class ProjectSummarySuccess(
    val requestId: String,
    val runId: String,
    val inputVersion: String,
    val resultVersion: String,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val summary: ProjectSummaryContent,
)

data class ProjectSummaryContent(
    val statements: List<Statement>,
    val criteria: String,
    val unavailableReason: String?,
) {
    data class Statement(val section: String, val title: String, val explanation: String, val sources: List<Source>)
    data class Source(val type: String, val revision: Long?, val item: KnowledgeReference?, val evidence: List<String>)
}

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

    private fun finishWithoutResult(requestId: String, errorCode: String?, reason: String?) {
        val active = generation ?: return
        if (active.requestId != requestId) return
        require((errorCode?.isNotBlank() == true) xor (reason?.isNotBlank() == true))
        val next = if (errorCode ==
            null
        ) {
            ProjectConceptSummaryStatus.UNAVAILABLE
        } else {
            ProjectConceptSummaryStatus.FAILED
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
