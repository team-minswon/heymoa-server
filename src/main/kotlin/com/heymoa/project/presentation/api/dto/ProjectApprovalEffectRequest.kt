package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.project.application.dto.KnowledgeReferenceType
import com.heymoa.project.domain.KnowledgeTaskStatus
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotEmpty

data class ProjectReviewSupportRequest(
    @field:Valid val item: ProjectComparisonReferenceRequest,
    @field:NotEmpty(message = "CITATION_MISSING") val citations: List<String>,
) {
    @JsonIgnore
    @AssertTrue(message = "ENDPOINT_TYPE_MISMATCH")
    fun isItemReview() = item.type == KnowledgeReferenceType.REVIEW

    @JsonIgnore
    @AssertTrue(message = "CITATION_ID_INVALID")
    fun isCitationsTsid() = citations.all { TSID.isValid(it) }

    @JsonIgnore
    @AssertTrue(message = "CITATION_DUPLICATED")
    fun isCitationsDistinct() = citations.distinct().size == citations.size

    fun claim() = item.claim(citations)
}

/** 생략과 명시 null 은 원문에 보존하며 이 DTO 에서는 전송 값의 형식만 검사합니다. */
data class ProjectApprovalUpdateRequest(
    @field:Valid val target: ProjectComparisonReferenceRequest,
    @field:NotEmpty(message = "SUPPORT_MISSING") @field:Valid val support: List<ProjectReviewSupportRequest>,
    @param:JsonSetter(nulls = Nulls.FAIL) val content: String? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val current: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val taskStatus: KnowledgeTaskStatus? = null,
    val assigneeText: String? = null,
    val dueText: String? = null,
) {
    @JsonIgnore
    @AssertTrue(message = "ENDPOINT_TYPE_MISMATCH")
    fun isTargetApproved() = target.type == KnowledgeReferenceType.APPROVED

    @JsonIgnore
    @AssertTrue(message = "CONTENT_BLANK")
    fun isContentPresentOrAbsent() = content?.isBlank() != true

    @JsonIgnore
    @AssertTrue(message = "ASSIGNEE_BLANK")
    fun isAssigneePresentOrAbsent() = assigneeText?.isBlank() != true

    @JsonIgnore
    @AssertTrue(message = "DUE_BLANK")
    fun isDuePresentOrAbsent() = dueText?.isBlank() != true
}

data class ProjectApprovalAdditionRequest(
    @field:Valid val source: ProjectReviewSupportRequest,
    val assigneeText: String? = null,
    val dueText: String? = null,
) {
    @JsonIgnore
    @AssertTrue(message = "ASSIGNEE_BLANK")
    fun isAssigneePresentOrAbsent() = assigneeText?.isBlank() != true

    @JsonIgnore
    @AssertTrue(message = "DUE_BLANK")
    fun isDuePresentOrAbsent() = dueText?.isBlank() != true
}
