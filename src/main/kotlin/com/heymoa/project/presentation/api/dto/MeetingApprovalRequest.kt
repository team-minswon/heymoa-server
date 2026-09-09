package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.MeetingApprovalBasisCommand
import com.heymoa.project.application.dto.MeetingApprovalReference
import com.heymoa.project.application.dto.MeetingApprovalReferenceType
import com.heymoa.project.application.dto.MeetingApprovalRelation
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import io.hypersistence.tsid.TSID

/** 사람이 비교 제안 중 고른 것을 비교 결과와 같은 모양으로 받습니다. 생략과 명시 null 은 원문에서 따로 읽습니다. */
data class MeetingApprovalRequest(
    val requestId: String,
    val workspaceId: String,
    val projectId: String,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val reviewId: String,
    val reviewRevision: Long,
    val comparison: Comparison,
    val relations: List<ProjectComparisonResultRequest.Relation>,
    val updates: List<ProjectApprovalUpdateRequest>,
    val additions: List<ProjectApprovalAdditionRequest>,
) {
    data class Comparison(val requestId: String, val runId: String, val resultVersion: String) {
        init {
            if (!listOf(
                    requestId,
                    runId,
                    resultVersion,
                ).all(TSID::isValid)
            ) {
                throw ProjectAnalysisResultInvalidException()
            }
        }
    }

    init {
        if (!listOf(requestId, workspaceId, projectId, reviewId).all(TSID::isValid) ||
            descriptionRevision < 0 || approvalVersion < 0 || reviewRevision <= 0
        ) {
            throw ProjectAnalysisResultInvalidException()
        }
    }

    fun basis(requestedBy: String, noteId: String) = MeetingApprovalBasisCommand(
        requestedBy, workspaceId, projectId, noteId, descriptionRevision, approvalVersion, reviewId, reviewRevision,
        comparison.requestId, comparison.runId, comparison.resultVersion,
    )

    fun relations() = relations.map {
        MeetingApprovalRelation(
            it.source.endpoint(), it.target.endpoint(), it.kind, it.label, it.definitionVersion, it.reason,
            it.conditions, it.source.claim(it.source.type, it.citations).evidence,
            it.target.claim(it.target.type, it.approvedEvidence).evidence,
        )
    }

    private fun ProjectComparisonReferenceRequest.endpoint() = MeetingApprovalReference(
        MeetingApprovalReferenceType.valueOf(type.name),
        claim(type).reference,
    )
}
