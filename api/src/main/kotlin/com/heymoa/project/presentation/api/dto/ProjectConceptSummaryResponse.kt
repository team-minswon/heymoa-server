package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectConceptSummaryResult
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.project.domain.ProjectSummarySection
import com.heymoa.project.domain.ProjectSummarySourceType

data class ProjectConceptSummaryResponse(
    val projectId: String,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val status: ProjectConceptSummaryStatus,
    val generation: GenerationResponse?,
    val result: ResultResponse?,
    val stale: Boolean?,
) {
    data class GenerationResponse(
        val requestId: String,
        val descriptionRevision: Long,
        val approvalVersion: Long,
        val errorCode: String?,
        val unavailableReason: String?,
    )
    data class ResultResponse(
        val requestId: String,
        val runId: String,
        val inputVersion: String,
        val resultVersion: String,
        val descriptionRevision: Long,
        val approvalVersion: Long,
        val summary: SummaryResponse,
    )
    data class SummaryResponse(
        val statements: List<StatementResponse>,
        val criteria: String,
        val unavailableReason: String?,
    )
    data class StatementResponse(
        val section: ProjectSummarySection,
        val title: String,
        val explanation: String,
        val sources: List<SourceResponse>,
    )
    data class SourceResponse(
        val type: ProjectSummarySourceType,
        val revision: Long?,
        val item: ApprovedKnowledgeReferenceResponse?,
        val evidence: List<String>,
    )
    companion object {
        fun from(value: ProjectConceptSummaryResult) = ProjectConceptSummaryResponse(
            value.projectId,
            value.descriptionRevision,
            value.approvalVersion,
            value.status,
            value.generation?.let {
                GenerationResponse(
                    it.requestId,
                    it.descriptionRevision,
                    it.approvalVersion,
                    it.errorCode,
                    it.unavailableReason,
                )
            },
            value.result?.let {
                ResultResponse(
                    it.requestId,
                    it.runId,
                    it.inputVersion,
                    it.resultVersion,
                    it.descriptionRevision,
                    it.approvalVersion,
                    SummaryResponse(
                        it.summary.statements.map { statement ->
                            StatementResponse(
                                statement.section,
                                statement.title,
                                statement.explanation,
                                statement.sources.map { source ->
                                    SourceResponse(
                                        source.type,
                                        source.revision,
                                        source.item?.let(ApprovedKnowledgeReferenceResponse::from),
                                        source.evidence,
                                    )
                                },
                            )
                        },
                        it.summary.criteria,
                        it.summary.unavailableReason,
                    ),
                )
            },
            value.stale,
        )
    }
}
