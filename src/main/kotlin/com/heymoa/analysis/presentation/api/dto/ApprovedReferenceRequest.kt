package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.project.domain.KnowledgeReference
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min

/** 프로젝트 항목 참조. 지식 노드·할 일 모두 `{type: APPROVED, itemId, revision}` 이다. */
data class ApprovedReferenceRequest(
    val type: String,
    @field:Tsid val itemId: String,
    @field:Min(1) val revision: Long,
) {
    @JsonIgnore
    @AssertTrue
    fun isShapeValid() = type == "APPROVED"

    fun toReference() = KnowledgeReference(itemId, revision)
}
