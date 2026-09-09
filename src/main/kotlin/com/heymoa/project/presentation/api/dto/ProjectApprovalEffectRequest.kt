package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.domain.KnowledgeTaskStatus

data class ProjectReviewSupportRequest(val item: ProjectComparisonReferenceRequest, val citations: List<String>) {
    init {
        if (citations.isEmpty()) throw ProjectAnalysisResultInvalidException()
    }
    fun claim() = item.claim(ProjectComparisonReferenceType.REVIEW, citations)
}

/** 생략과 명시 null은 원문에 보존하며 이 DTO에서는 전송 값의 형식만 검사합니다. */
data class ProjectApprovalUpdateRequest(
    val target: ProjectComparisonReferenceRequest,
    val support: List<ProjectReviewSupportRequest>,
    @param:JsonSetter(nulls = Nulls.FAIL) val content: String? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val current: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL) val taskStatus: KnowledgeTaskStatus? = null,
    val assigneeText: String? = null,
    val dueText: String? = null,
) {
    init {
        if (support.isEmpty() || content?.isBlank() == true || assigneeText?.isBlank() == true ||
            dueText?.isBlank() == true
        ) {
            throw ProjectAnalysisResultInvalidException()
        }
    }
}

data class ProjectApprovalAdditionRequest(
    val source: ProjectReviewSupportRequest,
    val assigneeText: String? = null,
    val dueText: String? = null,
) {
    init {
        if (assigneeText?.isBlank() == true || dueText?.isBlank() == true) throw ProjectAnalysisResultInvalidException()
    }
}
