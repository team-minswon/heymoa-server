package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.project.application.dto.KnowledgeReferenceType
import com.heymoa.project.application.dto.ProjectComparisonClaims
import com.heymoa.project.domain.ProjectRelationJudgment
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

/** 비교 성공 결과의 전송 형태. 형식 규칙은 validator 애노테이션이고 메시지가 사유 코드다. 보관 입력과의 대조는 서비스가 한다. */
data class ProjectComparisonResultRequest(
    @field:Valid val relations: List<Relation>,
    @field:Valid val updates: List<ProjectApprovalUpdateRequest>,
    @field:Valid val additions: List<ProjectApprovalAdditionRequest>,
    val limitations: List<String>,
    @field:Valid val unresolved: List<Unresolved>,
) {
    @JsonIgnore
    @AssertTrue(message = "LIMITATION_BLANK")
    fun isLimitationsPresent() = limitations.none { it.isBlank() }

    @JsonIgnore
    @AssertTrue(message = "UPDATE_TARGET_DUPLICATED")
    fun isUpdateTargetsDistinct() = updates.map { it.target }.distinct().size == updates.size

    @JsonIgnore
    @AssertTrue(message = "ADDITION_SOURCE_DUPLICATED")
    fun isAdditionSourcesDistinct() = additions.map { it.source.item }.distinct().size == additions.size

    fun claims() = ProjectComparisonClaims(
        relations.map { it.source.claim(it.citations) } +
            updates.flatMap { it.support }.map { it.claim() } + additions.map { it.source.claim() } +
            unresolved.map { it.item.claim() },
        relations.map { it.target.claim(it.approvedEvidence) } + updates.map { it.target.claim() },
    )

    data class Relation(
        @field:Valid val source: ProjectComparisonReferenceRequest,
        @field:Valid val target: ProjectComparisonReferenceRequest,
        @field:NotBlank(message = "KIND_BLANK") val kind: String,
        @field:NotBlank(message = "LABEL_BLANK") val label: String,
        @field:Min(1, message = "DEFINITION_VERSION_INVALID") val definitionVersion: Long,
        val judgment: ProjectRelationJudgment,
        @field:NotBlank(message = "REASON_BLANK") val reason: String,
        @param:JsonProperty(required = true) val conditions: String?,
        val citations: List<String>,
        val approvedEvidence: List<String>,
    ) {
        @JsonIgnore
        @AssertTrue(message = "ENDPOINT_TYPE_MISMATCH")
        fun isEndpointsTyped() =
            source.type == KnowledgeReferenceType.REVIEW && target.type == KnowledgeReferenceType.APPROVED

        @JsonIgnore
        @AssertTrue(message = "CONDITIONS_BLANK")
        fun isConditionsPresentOrAbsent() = conditions?.isBlank() != true

        @JsonIgnore
        @AssertTrue(message = "CITATION_ID_INVALID")
        fun isCitationsTsid() = citations.all { TSID.isValid(it) }

        @JsonIgnore
        @AssertTrue(message = "CITATION_DUPLICATED")
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        @JsonIgnore
        @AssertTrue(message = "APPROVED_EVIDENCE_ID_INVALID")
        fun isApprovedEvidenceTsid() = approvedEvidence.all { TSID.isValid(it) }

        @JsonIgnore
        @AssertTrue(message = "APPROVED_EVIDENCE_DUPLICATED")
        fun isApprovedEvidenceDistinct() = approvedEvidence.distinct().size == approvedEvidence.size
    }

    data class Unresolved(
        @field:Valid val item: ProjectComparisonReferenceRequest,
        @field:NotBlank(message = "UNRESOLVED_REASON_BLANK") val reason: String,
    ) {
        @JsonIgnore
        @AssertTrue(message = "ENDPOINT_TYPE_MISMATCH")
        fun isItemReview() = item.type == KnowledgeReferenceType.REVIEW
    }
}
