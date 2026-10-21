package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import java.time.LocalDate

data class AddMeetingReviewItemRequest(
    @field:Min(1) val expectedReviewVersion: Long,
    val kind: ProposalKind,
    @field:NotBlank val content: String,
    val citations: List<@Valid CitationRequest> = emptyList(),
    @field:Valid val assignee: AssigneeRequest? = null,
    val due: LocalDate? = null,
    val topicOrdinal: Int? = null,
) {
    @JsonIgnore
    @AssertTrue(message = "{heymoa.review.duplicateQuote}")
    fun isCitationsDistinct() = citations.map { it.segmentId }.distinct().size == citations.size

    data class CitationRequest(val segmentId: String, val role: CitationRole) {
        fun toCitation() = ReviewCitation(segmentId, role)
    }
}
