package com.heymoa.project.presentation.api.dto

import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.project.application.dto.ProjectComparisonClaims
import com.heymoa.project.domain.KnowledgeReference
import jakarta.validation.constraints.Min

enum class ProjectComparisonReferenceType { REVIEW, APPROVED }

/** 항목 참조. 어느 쪽(REVIEW·APPROVED)이어야 하는지는 담는 쪽이 `ENDPOINT_TYPE_MISMATCH` 로 본다. */
data class ProjectComparisonReferenceRequest(
    val type: ProjectComparisonReferenceType,
    @field:Tsid(message = "REFERENCE_ID_INVALID") val itemId: String,
    @field:Min(1, message = "REFERENCE_REVISION_INVALID") val revision: Long,
) {
    fun claim(evidence: List<String> = emptyList()) =
        ProjectComparisonClaims.Claim(KnowledgeReference(itemId, revision), evidence)
}
