package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

data class AddMeetingReviewItemRequest(
    @field:Min(1) val expectedReviewVersion: Long,
    val kind: ProposalKind,
    @field:NotBlank val content: String,
    @field:Valid val citations: List<CitationRequest> = emptyList(),
    val assigneeText: String? = null,
    val dueText: String? = null,
) {
    data class CitationRequest(val segmentId: String, val role: CitationRole) {
        init {
            if (!TSID.isValid(segmentId)) throw MeetingReviewInvalidException()
        }

        fun toCitation() = ReviewCitation(segmentId, role)
    }
}
