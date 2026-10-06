package com.heymoa.project.presentation.api.dto

import com.heymoa.analysis.presentation.api.dto.AssigneeResponse
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsResult
import com.heymoa.project.application.dto.TraversedKnowledgeRelation
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.ProposalKind
import java.time.LocalDate

/** 몇 번째 홉에서 닿았는지가 붙은 관계. 근거는 싣지 않는다 — 필요하면 항목 상세가 낸다. */
data class TraversedRelationResponse(
    val hop: Int,
    val id: String,
    val source: ApprovedKnowledgeReferenceResponse,
    val target: ApprovedKnowledgeReferenceResponse,
    val kind: String,
    val label: String,
    val definitionVersion: Long,
    val reason: String?,
    val conditions: String?,
    val current: Boolean,
) {
    companion object {
        fun from(traversed: TraversedKnowledgeRelation) = with(traversed.relation) {
            TraversedRelationResponse(
                traversed.hop,
                id,
                ApprovedKnowledgeReferenceResponse.from(source),
                ApprovedKnowledgeReferenceResponse.from(target),
                kind,
                label,
                definitionVersion,
                reason,
                conditions,
                current,
            )
        }
    }
}

/** 돌려준 관계의 끝점 항목. 근거는 싣지 않는다. */
data class TraversedItemResponse(
    val reference: ApprovedKnowledgeReferenceResponse,
    val kind: ProposalKind,
    val content: String,
    val current: Boolean,
    val taskStatus: KnowledgeTaskStatus?,
    val assignee: AssigneeResponse?,
    val due: LocalDate?,
) {
    companion object {
        fun from(item: ProjectKnowledgeItem) = TraversedItemResponse(
            ApprovedKnowledgeReferenceResponse.from(item.reference),
            item.kind,
            item.content,
            item.current,
            item.taskStatus,
            item.assignee?.let(AssigneeResponse::from),
            item.due,
        )
    }
}

/**
 * `truncated` 는 이어 받을 페이지가 있다는 뜻이 아니라 요청이 과했다는 신호다. 이어 읽기 커서를
 * 두지 않으므로 부르는 쪽이 확장할 항목을 줄이거나 홉을 낮춰 다시 부른다.
 */
data class ProjectKnowledgeRelationsResponse(
    val approvalVersion: Long,
    val relations: List<TraversedRelationResponse>,
    val items: List<TraversedItemResponse>,
    val truncated: Boolean,
    val truncatedAtHop: Int?,
) {
    companion object {
        fun from(result: ProjectKnowledgeRelationsResult) = ProjectKnowledgeRelationsResponse(
            result.approvalVersion,
            result.relations.map(TraversedRelationResponse::from),
            result.items.map(TraversedItemResponse::from),
            result.truncated,
            result.truncatedAtHop,
        )
    }
}
