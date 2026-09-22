package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.ProjectSummaryContent
import com.heymoa.project.domain.ProjectSummarySection
import com.heymoa.project.domain.ProjectSummarySourceType
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty

/**
 * 요약 성공 결과의 전송 형태.
 *
 * **`@field:Valid` 를 타입 인자로 옮기지 않습니다.** Hibernate Validator 가 `HV000271` 로 권하지만,
 * Kotlin 에서 옮기면 애노테이션이 필드의 제네릭 서명에 안 실려 안쪽 검증이 조용히 꺼집니다
 * (APP-677). 경고를 남기고 검증을 지킵니다 — `ProjectSummaryResultRequestTest` 가 잡아 둡니다.
 *
 * 형식 규칙은 validator 애노테이션이고, 깨지면 그 필드 경로가 거절 로그에 남는다.
 * 출처가 보관 입력에 있는지는 서비스가 본다.
 */
data class ProjectSummaryResultRequest(
    @field:Valid val statements: List<Statement>,
    @field:NotBlank val criteria: String,
    val unavailableReason: String?,
) {
    @JsonIgnore
    @AssertTrue
    fun isUnavailableReasonPresentOrAbsent() = unavailableReason?.isBlank() != true

    @JsonIgnore
    @AssertTrue
    fun isStatementsOrUnavailable() = statements.isEmpty() == (unavailableReason != null)

    fun toContent() = ProjectSummaryContent(statements.map { it.toStatement() }, criteria, unavailableReason)

    data class Statement(
        val section: ProjectSummarySection,
        @field:NotBlank val title: String,
        @field:NotBlank val explanation: String,
        @field:NotEmpty @field:Valid val sources: List<Source>,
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

        data class Description(@field:Min(0) val revision: Long) : Source {
            override fun toSource() =
                ProjectSummaryContent.Source(ProjectSummarySourceType.DESCRIPTION, revision, null, emptyList())
        }

        data class Approved(@field:Valid val item: Reference, @field:NotEmpty val evidence: List<String>) : Source {
            @JsonIgnore
            @AssertTrue
            fun isEvidenceDistinct() = evidence.distinct().size == evidence.size

            override fun toSource() =
                ProjectSummaryContent.Source(ProjectSummarySourceType.APPROVED, null, item.toReference(), evidence)
        }
    }

    data class Reference(val type: ProjectSummarySourceType, val itemId: String, @field:Min(1) val revision: Long) {
        @JsonIgnore
        @AssertTrue
        fun isApproved() = type == ProjectSummarySourceType.APPROVED

        fun toReference() = KnowledgeReference(itemId, revision)
    }
}
