package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.ProjectSummaryContent
import com.heymoa.project.domain.ProjectSummarySection
import com.heymoa.project.domain.ProjectSummarySourceType
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty

/** 요약 성공 결과의 전송 형태. 형식 규칙은 validator 애노테이션이고 메시지가 사유 코드다. 출처가 보관 입력에 있는지는 서비스가 본다. */
data class ProjectSummaryResultRequest(
    @field:Valid val statements: List<Statement>,
    @field:NotBlank(message = "CRITERIA_BLANK") val criteria: String,
    val unavailableReason: String?,
) {
    @JsonIgnore
    @AssertTrue(message = "UNAVAILABLE_REASON_BLANK")
    fun isUnavailableReasonPresentOrAbsent() = unavailableReason?.isBlank() != true

    @JsonIgnore
    @AssertTrue(message = "STATEMENTS_UNAVAILABLE_MISMATCH")
    fun isStatementsOrUnavailable() = statements.isEmpty() == (unavailableReason != null)

    fun toContent() = ProjectSummaryContent(statements.map { it.toStatement() }, criteria, unavailableReason)

    data class Statement(
        val section: ProjectSummarySection,
        @field:NotBlank(message = "TITLE_BLANK") val title: String,
        @field:NotBlank(message = "EXPLANATION_BLANK") val explanation: String,
        @field:NotEmpty(message = "SOURCES_MISSING") @field:Valid val sources: List<Source>,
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

        data class Description(@field:Min(0, message = "SOURCE_REVISION_INVALID") val revision: Long) : Source {
            override fun toSource() =
                ProjectSummaryContent.Source(ProjectSummarySourceType.DESCRIPTION, revision, null, emptyList())
        }

        data class Approved(
            @field:Valid val item: Reference,
            @field:NotEmpty(message = "SOURCE_EVIDENCE_MISSING") val evidence: List<String>,
        ) : Source {
            @JsonIgnore
            @AssertTrue(message = "SOURCE_EVIDENCE_DUPLICATED")
            fun isEvidenceDistinct() = evidence.distinct().size == evidence.size

            override fun toSource() =
                ProjectSummaryContent.Source(ProjectSummarySourceType.APPROVED, null, item.toReference(), evidence)
        }
    }

    data class Reference(
        val type: ProjectSummarySourceType,
        @field:Tsid(message = "REFERENCE_ID_INVALID") val itemId: String,
        @field:Min(1, message = "REFERENCE_REVISION_INVALID") val revision: Long,
    ) {
        @JsonIgnore
        @AssertTrue(message = "SOURCE_TYPE_MISMATCH")
        fun isApproved() = type == ProjectSummarySourceType.APPROVED

        fun toReference() = KnowledgeReference(itemId, revision)
    }
}
