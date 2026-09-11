package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import java.time.LocalDate

data class AddMeetingReviewItemRequest(
    @field:Min(1) val expectedReviewVersion: Long,
    val kind: ProposalKind,
    @field:NotBlank val content: String,
    @field:Valid val citations: List<CitationRequest> = emptyList(),
    @field:Valid val assignee: AssigneeRequest? = null,
    val due: LocalDate? = null,
) {
    @JsonIgnore
    @AssertTrue(message = "같은 발화를 두 번 인용할 수 없습니다.")
    fun isCitationsDistinct() = citations.map { it.segmentId }.distinct().size == citations.size

    data class CitationRequest(@field:Tsid val segmentId: String, val role: CitationRole) {
        fun toCitation() = ReviewCitation(segmentId, role)
    }
}
