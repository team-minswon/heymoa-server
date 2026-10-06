package com.heymoa.project.presentation.api.dto

import com.heymoa.analysis.presentation.api.dto.AssigneeResponse
import com.heymoa.project.application.dto.ProjectKnowledgeDetailResult
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeListResult
import com.heymoa.project.application.dto.ProjectKnowledgePage
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.ProposalKind
import java.time.LocalDate

data class ApprovedKnowledgeReferenceResponse(val itemId: String, val revision: Long, val type: String = "APPROVED") {
    companion object {
        fun from(ref: KnowledgeReference) = ApprovedKnowledgeReferenceResponse(ref.itemId, ref.revision)
    }
}

data class ProjectKnowledgeItemResponse(
    val reference: ApprovedKnowledgeReferenceResponse,
    val kind: ProposalKind,
    val content: String,
    val current: Boolean,
    val taskStatus: KnowledgeTaskStatus?,
    val assignee: AssigneeResponse?,
    val due: LocalDate?,
    val evidence: List<String>,
) {
    companion object {
        fun from(item: ProjectKnowledgeItem) = ProjectKnowledgeItemResponse(
            ApprovedKnowledgeReferenceResponse.from(item.reference),
            item.kind,
            item.content,
            item.current,
            item.taskStatus,
            item.assignee?.let(AssigneeResponse::from),
            item.due,
            item.evidence,
        )
    }
}

data class ProjectKnowledgeRelationResponse(
    val id: String,
    val source: ApprovedKnowledgeReferenceResponse,
    val target: ApprovedKnowledgeReferenceResponse,
    val kind: String,
    val label: String,
    val definitionVersion: Long,
    val reason: String?,
    val conditions: String?,
    val current: Boolean,
    val evidence: List<String>,
) {
    companion object {
        fun from(relation: ProjectKnowledgeRelation) = ProjectKnowledgeRelationResponse(
            relation.id, ApprovedKnowledgeReferenceResponse.from(relation.source),
            ApprovedKnowledgeReferenceResponse.from(relation.target),
            relation.kind, relation.label, relation.definitionVersion, relation.reason,
            relation.conditions, relation.current, relation.evidence,
        )
    }
}

data class ProjectKnowledgeEvidenceResponse(
    val id: String,
    val noteId: String,
    val segmentId: String,
    val text: String,
    val originalProposalRef: OriginalProposalReferenceResponse?,
) {
    data class OriginalProposalReferenceResponse(val proposalId: String, val revision: Long)
    companion object {
        fun from(evidence: ProjectKnowledgeEvidence) = ProjectKnowledgeEvidenceResponse(
            evidence.id,
            evidence.noteId,
            evidence.segmentId,
            evidence.text,
            evidence.originalProposalRef?.let { OriginalProposalReferenceResponse(it.proposalId, it.revision) },
        )
    }
}

data class ProjectKnowledgePageResponse<T>(val items: List<T>, val hasMore: Boolean, val nextAfterId: String?) {
    companion object {
        fun <T, R> from(page: ProjectKnowledgePage<T>, convert: (T) -> R) =
            ProjectKnowledgePageResponse(page.items.map(convert), page.hasMore, page.nextAfterId)
    }
}

data class ProjectKnowledgeListResponse(
    val approvalVersion: Long,
    val items: List<ProjectKnowledgeItemResponse>,
    val hasMore: Boolean,
    val nextAfterId: String?,
) {
    companion object {
        fun from(result: ProjectKnowledgeListResult) = ProjectKnowledgeListResponse(
            result.approvalVersion,
            result.page.items.map(ProjectKnowledgeItemResponse::from),
            result.page.hasMore,
            result.page.nextAfterId,
        )
    }
}

data class ProjectKnowledgeDetailResponse(
    val approvalVersion: Long,
    val item: ProjectKnowledgeItemResponse,
    val relations: ProjectKnowledgePageResponse<ProjectKnowledgeRelationResponse>?,
    val evidence: ProjectKnowledgePageResponse<ProjectKnowledgeEvidenceResponse>?,
) {
    companion object {
        fun from(result: ProjectKnowledgeDetailResult) = ProjectKnowledgeDetailResponse(
            result.approvalVersion,
            ProjectKnowledgeItemResponse.from(result.item),
            result.relations?.let { ProjectKnowledgePageResponse.from(it, ProjectKnowledgeRelationResponse::from) },
            result.evidence?.let { ProjectKnowledgePageResponse.from(it, ProjectKnowledgeEvidenceResponse::from) },
        )
    }
}
