package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.ProjectSummaryContent
import com.heymoa.project.domain.ProjectSummarySection
import com.heymoa.project.domain.ProjectSummarySourceType

data class ProjectSummaryResultRequest(
    val statements: List<Statement>,
    val criteria: String,
    val unavailableReason: String?,
) {
    fun toContent() = ProjectSummaryContent(statements.map { it.toStatement() }, criteria, unavailableReason)

    data class Statement(
        val section: ProjectSummarySection,
        val title: String,
        val explanation: String,
        val sources: List<Source>,
    ) {
        fun toStatement() = ProjectSummaryContent.Statement(section, title, explanation, sources.map { it.toSource() })
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes(
        JsonSubTypes.Type(value = Source.Description::class, name = "DESCRIPTION"),
        JsonSubTypes.Type(value = Source.Approved::class, name = "APPROVED"),
    )
    sealed interface Source {
        fun toSource(): ProjectSummaryContent.Source

        data class Description(val revision: Long) : Source {
            override fun toSource() =
                ProjectSummaryContent.Source(ProjectSummarySourceType.DESCRIPTION, revision, null, emptyList())
        }

        data class Approved(val item: Reference, val evidence: List<String>) : Source {
            override fun toSource() =
                ProjectSummaryContent.Source(ProjectSummarySourceType.APPROVED, null, item.toReference(), evidence)
        }
    }

    data class Reference(val type: ProjectSummarySourceType, val itemId: String, val revision: Long) {
        init {
            if (type != ProjectSummarySourceType.APPROVED ||
                revision <= 0
            ) {
                throw ProjectAnalysisResultInvalidException()
            }
        }
        fun toReference() = KnowledgeReference(itemId, revision)
    }
}
