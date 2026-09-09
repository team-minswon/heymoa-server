package com.heymoa.project.domain

data class ProjectSummaryContent(
    val statements: List<Statement>,
    val criteria: String,
    val unavailableReason: String?,
) {

    data class Statement(
        val section: ProjectSummarySection,
        val title: String,
        val explanation: String,
        val sources: List<Source>,
    )
    data class Source(
        val type: ProjectSummarySourceType,
        val revision: Long?,
        val item: KnowledgeReference?,
        val evidence: List<String>,
    )
}

enum class ProjectSummarySection { PURPOSE_SCOPE, CONCEPTS, DIRECTION, OPEN_QUESTIONS }
enum class ProjectSummarySourceType { DESCRIPTION, APPROVED }
