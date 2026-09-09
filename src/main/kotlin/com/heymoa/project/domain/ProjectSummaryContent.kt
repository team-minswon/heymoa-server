package com.heymoa.project.domain

import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException

data class ProjectSummaryContent(
    val statements: List<Statement>,
    val criteria: String,
    val unavailableReason: String?,
) {
    init {
        if (criteria.isBlank() || statements.isEmpty() != (unavailableReason != null) ||
            unavailableReason?.isBlank() == true
        ) {
            throw ProjectAnalysisResultInvalidException()
        }
    }

    data class Statement(
        val section: ProjectSummarySection,
        val title: String,
        val explanation: String,
        val sources: List<Source>,
    ) {
        init {
            if (title.isBlank() || explanation.isBlank() ||
                sources.isEmpty()
            ) {
                throw ProjectAnalysisResultInvalidException()
            }
        }
    }
    data class Source(
        val type: ProjectSummarySourceType,
        val revision: Long?,
        val item: KnowledgeReference?,
        val evidence: List<String>,
    ) {
        init {
            val valid = when (type) {
                ProjectSummarySourceType.DESCRIPTION ->
                    revision != null && revision >= 0 && item == null &&
                        evidence.isEmpty()

                ProjectSummarySourceType.APPROVED -> revision == null && item != null && evidence.isNotEmpty() &&
                    evidence.distinct().size == evidence.size
            }
            if (!valid) throw ProjectAnalysisResultInvalidException()
        }
    }
}

enum class ProjectSummarySection { PURPOSE_SCOPE, CONCEPTS, DIRECTION, OPEN_QUESTIONS }
enum class ProjectSummarySourceType { DESCRIPTION, APPROVED }
