package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonGetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.NullNode
import com.fasterxml.jackson.databind.node.TextNode
import com.heymoa.analysis.application.dto.ReviewTextChange
import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.KnowledgeReferenceType
import com.heymoa.project.application.dto.MeetingApprovalBasisCommand
import com.heymoa.project.application.dto.MeetingApprovalReference
import com.heymoa.project.application.dto.MeetingApprovalRelation
import com.heymoa.project.application.dto.ProjectApprovalAddition
import com.heymoa.project.application.dto.ProjectApprovalEffects
import com.heymoa.project.application.dto.ProjectApprovalSupport
import com.heymoa.project.application.dto.ProjectApprovalUpdate
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty

/**
 * 회의 확정 요청. 사람이 비교 제안 중 고른 것을 비교 결과와 같은 모양(relations·updates·additions)으로 보낸다.
 *
 * 형식만 여기서 본다. 참조가 실제 검토본·승인 원본에 있는지, 판이 맞는지는 서비스가 잠금 아래에서 본다.
 * 효과의 검토 참조는 REVIEW, 대상은 APPROVED 이고 관계 끝점은 둘 다 허용한다(비교 결과와 같은 규칙).
 * 식별자 목록은 `List<@Tsid String>` 이 validator 에 안 걸려 `@AssertTrue` 로 원소를 직접 본다.
 */
data class MeetingApprovalRequest(
    @field:Tsid val requestId: String,
    @field:Tsid val workspaceId: String,
    @field:Tsid val projectId: String,
    @field:Min(0) val descriptionRevision: Long,
    @field:Min(0) val approvalVersion: Long,
    @field:Tsid val reviewId: String,
    @field:Min(1) val reviewRevision: Long,
    @field:Valid val comparison: Comparison,
    @field:Valid val relations: List<Relation>,
    @field:Valid val updates: List<Update>,
    @field:Valid val additions: List<Addition>,
) {
    @JsonIgnore
    @AssertTrue(message = "같은 승인 항목에 효과를 두 번 줄 수 없습니다.")
    fun isUpdateTargetsDistinct() = updates.map { it.target.itemId }.distinct().size == updates.size

    data class Comparison(
        @field:Tsid val requestId: String,
        @field:Tsid val runId: String,
        @field:Tsid val resultVersion: String,
    )

    data class Reference(
        val type: KnowledgeReferenceType,
        @field:Tsid val itemId: String,
        @field:Min(1) val revision: Long,
    ) {
        fun toReference() = MeetingApprovalReference(type, KnowledgeReference(itemId, revision))
    }

    data class Support(@field:Valid val item: Reference, @field:NotEmpty val citations: List<String>) {
        @JsonIgnore
        @AssertTrue(message = "검토 항목 참조는 REVIEW 여야 합니다.")
        fun isItemReview() = item.type == KnowledgeReferenceType.REVIEW

        @JsonIgnore
        @AssertTrue(message = "인용 발화 ID 형식이 아닙니다.")
        fun isCitationsTsid() = citations.all { TSID.isValid(it) }

        fun toSupport() = ProjectApprovalSupport(item.toReference().reference, citations.distinct())
    }

    data class Relation(
        @field:Valid val source: Reference,
        @field:Valid val target: Reference,
        @field:NotBlank val kind: String,
        @field:NotBlank val label: String,
        @field:Min(1) val definitionVersion: Long,
        @field:NotBlank val reason: String,
        val conditions: String? = null,
        val citations: List<String> = emptyList(),
        val approvedEvidence: List<String> = emptyList(),
    ) {
        @JsonIgnore
        @AssertTrue(message = "조건은 비울 수 없습니다.")
        fun isConditionsPresentOrAbsent() = conditions?.isBlank() != true

        @JsonIgnore
        @AssertTrue(message = "인용 발화 ID 형식이 아닙니다.")
        fun isCitationsTsid() = citations.all { TSID.isValid(it) }

        @JsonIgnore
        @AssertTrue(message = "승인 근거 ID 형식이 아닙니다.")
        fun isApprovedEvidenceTsid() = approvedEvidence.all { TSID.isValid(it) }

        fun toRelation() = MeetingApprovalRelation(
            source.toReference(), target.toReference(), kind, label, definitionVersion, reason, conditions,
            citations.distinct(), approvedEvidence.distinct(),
        )
    }

    /**
     * 내용·현재성·업무 상태는 생략만 미변경이고 명시 null 은 400 이다. 담당·기한은 생략이 미변경, null 이 해제다. Jackson 은 생략과 null 을 못 가르므로 setter 로 받는다.
     * 재전송 대조가 이 DTO 를 다시 직렬화한 본문을 쓰므로 받은 모양 그대로(생략은 생략, null 은 null) 내보낸다.
     */
    class Update(
        @field:Valid val target: Reference,
        @field:NotEmpty @field:Valid val support: List<Support>,
        @param:JsonSetter(nulls = Nulls.FAIL) val content: String? = null,
        @param:JsonSetter(nulls = Nulls.FAIL) val current: Boolean? = null,
        @param:JsonSetter(nulls = Nulls.FAIL) val taskStatus: KnowledgeTaskStatus? = null,
    ) {
        private var assignee: ReviewTextChange? = null
        private var due: ReviewTextChange? = null

        @JsonSetter("assigneeText")
        fun setAssignee(value: String?) {
            assignee = ReviewTextChange(value)
        }

        @JsonSetter("dueText")
        fun setDue(value: String?) {
            due = ReviewTextChange(value)
        }

        @JsonGetter("assigneeText")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        fun assigneeTextNode(): JsonNode? = assignee?.node()

        @JsonGetter("dueText")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        fun dueTextNode(): JsonNode? = due?.node()

        @JsonIgnore
        @AssertTrue(message = "효과 대상은 APPROVED 여야 합니다.")
        fun isTargetApproved() = target.type == KnowledgeReferenceType.APPROVED

        @JsonIgnore
        @AssertTrue(message = "내용은 비울 수 없습니다.")
        fun isContentPresentOrAbsent() = content?.isBlank() != true

        @JsonIgnore
        @AssertTrue(message = "담당 원문은 비울 수 없습니다.")
        fun isAssigneePresentOrAbsent() = assignee?.value?.isBlank() != true

        @JsonIgnore
        @AssertTrue(message = "기한 원문은 비울 수 없습니다.")
        fun isDuePresentOrAbsent() = due?.value?.isBlank() != true

        fun toUpdate() = ProjectApprovalUpdate(
            target.toReference().reference,
            support.map { it.toSupport() },
            content,
            current,
            taskStatus,
            assignee,
            due,
        )

        private fun ReviewTextChange.node(): JsonNode = value?.let(TextNode::valueOf) ?: NullNode.instance
    }

    data class Addition(
        @field:Valid val source: Support,
        val assigneeText: String? = null,
        val dueText: String? = null,
    ) {
        @JsonIgnore
        @AssertTrue(message = "담당 원문은 비울 수 없습니다.")
        fun isAssigneePresentOrAbsent() = assigneeText?.isBlank() != true

        @JsonIgnore
        @AssertTrue(message = "기한 원문은 비울 수 없습니다.")
        fun isDuePresentOrAbsent() = dueText?.isBlank() != true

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
