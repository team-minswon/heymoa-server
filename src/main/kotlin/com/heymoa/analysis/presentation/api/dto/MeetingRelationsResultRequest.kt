package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.project.domain.KnowledgeTaskStatus
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import java.time.LocalDate

/**
 * 인용 목록의 TSID·null 원소는 메서드 규칙으로 본다. `List<@Tsid String>` 은 코틀린이 타입 인자 애노테이션을 바이트코드에 안 남겨
 * validator 가 안 물고(`AgentChatRequests` 참고), Jackson 코틀린 모듈은 `[null]` 을 통과시킨다.
 */
data class MeetingRelationsResultRequest(
    @field:Valid val contexts: List<Context>,
    @field:Valid val relations: List<Relation>,
    /** 뒤의 셋은 없으면 빈 목록으로 읽는다. */
    @field:Valid val assignments: List<Assignment> = emptyList(),
    @field:Valid val projectRelations: List<ProjectRelation> = emptyList(),
    @field:Valid val taskChanges: List<TaskChange> = emptyList(),
) {
    @JsonIgnore
    @AssertTrue(message = "ASSIGNMENT_DUPLICATED")
    fun isAssignmentsDistinct() = assignments.distinctBy { it.proposal.proposalId }.size == assignments.size

    fun toResult() = MeetingRelationsResult(
        contexts.map { it.toContext() },
        relations.map { it.toRelation() },
        assignments.map { it.toAssignment() },
        projectRelations.map { it.toProjectRelation() },
        taskChanges.map { it.toTaskChange() },
    )

    data class Context(
        @field:Valid val proposal: MeetingAnalysisReferenceRequest,
        @field:NotBlank(message = "EXPLANATION_BLANK") val explanation: String,
        val citations: List<String>,
        val judgment: MeetingRelationJudgment,
    ) {
        @JsonIgnore
        @AssertTrue(message = "CITATION_ID_INVALID")
        fun isCitationsTsid() = tsids(citations)

        @JsonIgnore
        @AssertTrue(message = "CITATION_DUPLICATED")
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        @JsonIgnore
        @AssertTrue(message = "PROPOSED_WITHOUT_CITATION")
        fun isProposedCited() = judgment != MeetingRelationJudgment.PROPOSED || citations.isNotEmpty()

        fun toContext() = MeetingRelationsResult.Context(proposal.toReference(), explanation, citations, judgment)
    }

    data class Relation(
        @field:Valid val source: MeetingAnalysisReferenceRequest,
        @field:Valid val target: MeetingAnalysisReferenceRequest,
        @field:NotBlank(message = "KIND_BLANK") val kind: String,
        @field:NotBlank(message = "LABEL_BLANK") val label: String,
        @field:Min(1, message = "DEFINITION_VERSION_INVALID") val definitionVersion: Long,
        @field:NotBlank(message = "REASON_BLANK") val reason: String,
        val judgment: MeetingRelationJudgment,
        val citations: List<String>,
    ) {
        @JsonIgnore
        @AssertTrue(message = "SELF_RELATION")
        fun isNotSelfRelation() = source.proposalId != target.proposalId

        @JsonIgnore
        @AssertTrue(message = "CITATION_ID_INVALID")
        fun isCitationsTsid() = tsids(citations)

        @JsonIgnore
        @AssertTrue(message = "CITATION_DUPLICATED")
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        @JsonIgnore
        @AssertTrue(message = "PROPOSED_WITHOUT_CITATION")
        fun isProposedCited() = judgment != MeetingRelationJudgment.PROPOSED || citations.isNotEmpty()

        fun toRelation() = MeetingRelationsResult.Relation(
            source.toReference(),
            target.toReference(),
            kind,
            label,
            definitionVersion,
            reason,
            judgment,
            citations,
        )
    }

    /** 할 일 명제 하나의 담당·기한. 값이 있으면 후보는 빈 목록이다. */
    data class Assignment(
        @field:Valid val proposal: MeetingAnalysisReferenceRequest,
        @param:JsonProperty(required = true) @field:Valid val assignee: AssigneeReferenceRequest?,
        @field:Valid val assigneeCandidates: List<AssigneeReferenceRequest>,
        @param:JsonProperty(required = true) val due: LocalDate?,
        val dueCandidates: List<LocalDate>,
        val citations: List<String>,
    ) {
        @JsonIgnore
        @AssertTrue(message = "CANDIDATE_NULL")
        @Suppress("SENSELESS_COMPARISON")
        fun isCandidatesPresent() = assigneeCandidates.all { it != null } && dueCandidates.all { it != null }

        @JsonIgnore
        @AssertTrue(message = "CANDIDATES_WITH_VALUE")
        fun isCandidatesOnlyWithoutValue() =
            (assignee == null || assigneeCandidates.isEmpty()) && (due == null || dueCandidates.isEmpty())

        @JsonIgnore
        @AssertTrue(message = "CITATION_ID_INVALID")
        fun isCitationsTsid() = tsids(citations)

        @JsonIgnore
        @AssertTrue(message = "CITATION_DUPLICATED")
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        fun toAssignment() = MeetingRelationsResult.Assignment(
            proposal.toReference(),
            assignee?.toReference(),
            assigneeCandidates.map { it.toReference() },
            due,
            dueCandidates,
            citations,
        )
    }

    /** 이번 회의 원장 명제 → 요청 판의 현재 지식 노드·할 일. */
    data class ProjectRelation(
        @field:Valid val source: MeetingAnalysisReferenceRequest,
        @field:Valid val target: ApprovedReferenceRequest,
        @field:NotBlank(message = "KIND_BLANK") val kind: String,
        @field:NotBlank(message = "LABEL_BLANK") val label: String,
        @field:Min(1, message = "DEFINITION_VERSION_INVALID") val definitionVersion: Long,
        val judgment: MeetingRelationJudgment,
        val endsTarget: Boolean,
        @field:NotBlank(message = "REASON_BLANK") val reason: String,
        @param:JsonProperty(required = true) val conditions: String?,
        val citations: List<String>,
        val approvedEvidence: List<String>,
    ) {
        @JsonIgnore
        @AssertTrue(message = "CONDITIONS_BLANK")
        fun isConditionsPresentOrAbsent() = conditions?.isBlank() != true

        @JsonIgnore
        @AssertTrue(message = "CITATION_ID_INVALID")
        fun isCitationsTsid() = tsids(citations) && tsids(approvedEvidence)

        @JsonIgnore
        @AssertTrue(message = "CITATION_DUPLICATED")
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        @JsonIgnore
        @AssertTrue(message = "PROPOSED_WITHOUT_CITATION")
        fun isProposedCited() = judgment != MeetingRelationJudgment.PROPOSED || citations.isNotEmpty()

        fun toProjectRelation() = MeetingRelationsResult.ProjectRelation(
            source.toReference(),
            target.toReference(),
            kind,
            label,
            definitionVersion,
            judgment,
            endsTarget,
            reason,
            conditions,
            citations,
            approvedEvidence,
        )
    }

    /** 기존 할 일의 변경 제안. 적지 않은 필드는 미변경이다. */
    data class TaskChange(
        @field:Valid val proposal: MeetingAnalysisReferenceRequest,
        @field:Valid val target: ApprovedReferenceRequest,
        val status: KnowledgeTaskStatus? = null,
        @field:Valid val assignee: AssigneeValue? = null,
        val due: DueValue? = null,
        @field:NotBlank(message = "REASON_BLANK") val reason: String,
        val citations: List<String>,
    ) {
        @JsonIgnore
        @AssertTrue(message = "CITATION_ID_INVALID")
        fun isCitationsTsid() = tsids(citations)

        @JsonIgnore
        @AssertTrue(message = "CITATION_DUPLICATED")
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        fun toTaskChange() = MeetingRelationsResult.TaskChange(
            proposal.toReference(),
            target.toReference(),
            status,
            assignee?.let { MeetingRelationsResult.Value(it.value?.toReference()) },
            due?.let { MeetingRelationsResult.Value(it.value) },
            reason,
            citations,
        )

        /** `value` 가 null 이면 해제다. */
        data class AssigneeValue(@param:JsonProperty(required = true) @field:Valid val value: AssigneeReferenceRequest?)

        /** `value` 가 null 이면 해제다. */
        data class DueValue(@param:JsonProperty(required = true) val value: LocalDate?)
    }

    companion object {
        @Suppress("SENSELESS_COMPARISON")
        private fun tsids(ids: List<String>) = ids.all { it != null && TSID.isValid(it) }
    }
}
