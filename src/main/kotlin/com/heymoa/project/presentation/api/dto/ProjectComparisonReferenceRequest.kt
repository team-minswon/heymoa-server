package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectComparisonClaims
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.domain.KnowledgeReference
import io.hypersistence.tsid.TSID

enum class ProjectComparisonReferenceType { REVIEW, APPROVED }
enum class ProjectRelationJudgment { PROPOSED, UNCERTAIN }

data class ProjectComparisonReferenceRequest(
    val type: ProjectComparisonReferenceType,
    val itemId: String,
    val revision: Long,
) {
    fun claim(
        expected: ProjectComparisonReferenceType,
        evidence: List<String> = emptyList(),
    ): ProjectComparisonClaims.Claim {
        if (type != expected || !TSID.isValid(itemId) || revision <= 0 ||
            evidence.distinct().size != evidence.size || evidence.any { !TSID.isValid(it) }
        ) {
            throw ProjectAnalysisResultInvalidException()
        }
        return ProjectComparisonClaims.Claim(KnowledgeReference(itemId, revision), evidence)
    }
}
