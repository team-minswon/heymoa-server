package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import java.time.LocalDate

/** ITEM_ENRICHMENT 결과입니다. 할 일 명제마다 하나씩입니다. */
data class MeetingItemEnrichmentResultRequest(val assignments: List<@Valid Assignment>) {
    @JsonIgnore
    @AssertTrue
    fun isAssignmentsDistinct() = assignments.distinctBy { it.proposal.proposalId }.size == assignments.size

    fun toResult() = MeetingItemEnrichmentResult(assignments.map { it.toAssignment() })

    data class Assignment(
        @field:Valid val proposal: MeetingAnalysisReferenceRequest,
        @param:JsonProperty(required = true) @field:Valid val assignee: AssigneeReferenceRequest?,
        @param:JsonProperty(required = true) val due: LocalDate?,
        val citations: List<String>,
    ) {
        @JsonIgnore
        @AssertTrue
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        fun toAssignment() = MeetingItemEnrichmentResult.Assignment(
            proposal.toReference(),
            assignee?.toReference(),
            due,
            citations,
        )
    }
}
