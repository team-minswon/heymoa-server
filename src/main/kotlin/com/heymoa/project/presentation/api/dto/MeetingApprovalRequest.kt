package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.KnowledgeReferenceType
import com.heymoa.project.application.dto.MeetingApprovalBasisCommand
import com.heymoa.project.application.dto.MeetingApprovalReference
import com.heymoa.project.application.dto.MeetingApprovalRelation
import com.heymoa.project.application.dto.ProjectApprovalAddition
import com.heymoa.project.application.dto.ProjectApprovalEffects
import com.heymoa.project.application.dto.ProjectApprovalSupport
import com.heymoa.project.application.dto.ProjectApprovalTextChange
import com.heymoa.project.application.dto.ProjectApprovalUpdate
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size

/**
 * 회의 확정 요청. 사람이 비교 제안 중 고른 것을 비교 결과와 같은 모양(relations·updates·additions)으로 보낸다.
 *
 * **updates 의 담당·기한은 래퍼다.** `assignee` 를 생략하면 미변경, `{ "value": null }` 은 명시적 해제다.
 * Jackson 만으로는 생략과 null 을 못 가르므로 계약에서 모양으로 가른다. additions 는 새 항목이라 해제가 없다.
 *
 * 형식만 여기서 본다. 참조가 실제 검토본·승인 원본에 있는지, 판이 맞는지는 서비스가 잠금 아래에서 본다.
 */
data class MeetingApprovalRequest(
    @field:Size(min = 13, max = 13) val requestId: String,
    @field:Size(min = 13, max = 13) val workspaceId: String,
    @field:Size(min = 13, max = 13) val projectId: String,
    @field:Min(0) val descriptionRevision: Long,
    @field:Min(0) val approvalVersion: Long,
    @field:Size(min = 13, max = 13) val reviewId: String,
    @field:Min(1) val reviewRevision: Long,
    @field:Valid val comparison: Comparison,
    @field:Valid val relations: List<Relation>,
    @field:Valid val updates: List<Update>,
    @field:Valid val additions: List<Addition>,
) {
    data class Comparison(
        @field:Size(min = 13, max = 13) val requestId: String,
        @field:Size(min = 13, max = 13) val runId: String,
        @field:Size(min = 13, max = 13) val resultVersion: String,
    )

    data class Reference(
        val type: KnowledgeReferenceType,
        @field:Size(min = 13, max = 13) val itemId: String,
        @field:Min(1) val revision: Long,
    ) {
        fun toReference() = MeetingApprovalReference(type, KnowledgeReference(itemId, revision))
    }

    data class Support(
        @field:Valid val item: Reference,
        @field:NotEmpty val citations: List<
            @Size(min = 13, max = 13)
            String,
            >,
    ) {
        fun toSupport() = ProjectApprovalSupport(item.toReference().reference, citations.distinct())
    }

    data class Relation(
        @field:Valid val source: Reference,
        @field:Valid val target: Reference,
        @field:NotBlank val kind: String,
        @field:NotBlank val label: String,
        @field:Min(1) val definitionVersion: Long,
        @field:NotBlank val reason: String,
        @field:Size(min = 1) val conditions: String? = null,
        val citations: List<
            @Size(min = 13, max = 13)
            String,
            > = emptyList(),
        val approvedEvidence: List<
            @Size(min = 13, max = 13)
            String,
            > = emptyList(),
    ) {
        fun toRelation() = MeetingApprovalRelation(
            source.toReference(), target.toReference(), kind, label, definitionVersion, reason, conditions,
            citations.distinct(), approvedEvidence.distinct(),
        )
    }

    /** `value` 가 null 이면 해제다. 래퍼 자체를 생략하면 미변경이다. */
    data class TextChange(@field:Size(min = 1) val value: String?)

    data class Update(
        @field:Valid val target: Reference,
        @field:NotEmpty @field:Valid val support: List<Support>,
        @field:Size(min = 1) val content: String? = null,
        val current: Boolean? = null,
        val taskStatus: KnowledgeTaskStatus? = null,
        @field:Valid val assignee: TextChange? = null,
        @field:Valid val due: TextChange? = null,
    ) {
        fun toUpdate() = ProjectApprovalUpdate(
            target.toReference().reference,
            support.map { it.toSupport() },
            content,
            current,
            taskStatus,
            assignee?.let { ProjectApprovalTextChange(it.value) },
            due?.let { ProjectApprovalTextChange(it.value) },
        )
    }

    data class Addition(
        @field:Valid val source: Support,
        @field:Size(min = 1) val assigneeText: String? = null,
        @field:Size(min = 1) val dueText: String? = null,
    ) {
        fun toAddition() = ProjectApprovalAddition(source.toSupport(), assigneeText, dueText)
    }

    fun toCommand(requestedBy: String, noteId: String, body: String) = ApproveMeetingReviewCommand(
        MeetingApprovalBasisCommand(
            requestedBy, workspaceId, projectId, noteId, descriptionRevision, approvalVersion, reviewId, reviewRevision,
            comparison.requestId, comparison.runId, comparison.resultVersion,
        ),
        requestId,
        body,
        relations.map { it.toRelation() },
        ProjectApprovalEffects(updates.map { it.toUpdate() }, additions.map { it.toAddition() }),
    )
}
