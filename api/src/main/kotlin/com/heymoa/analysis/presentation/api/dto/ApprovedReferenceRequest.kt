package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.shared.domain.KnowledgeReference
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min

/** 프로젝트 항목 참조. 지식 노드·할 일 모두 `{type: APPROVED, itemId, revision}` 입니다. */
data class ApprovedReferenceRequest(val type: String, val itemId: String, @field:Min(1) val revision: Long) {
    @JsonIgnore
    @AssertTrue
    fun isShapeValid() = type == "APPROVED"

    fun toReference() = KnowledgeReference(itemId, revision)
}
