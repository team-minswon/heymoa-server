package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.common.domain.InvalidTsidException
import com.heymoa.common.domain.reject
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
    init {
        reject(
            MeetingReviewRejectReason.ASSIGNEE_BLANK to (assigneeText?.isBlank() == true),
            MeetingReviewRejectReason.DUE_BLANK to (dueText?.isBlank() == true),
            MeetingReviewRejectReason.CITATION_DUPLICATED to
                (citations.map { it.segmentId }.distinct().size != citations.size),
        ) { MeetingReviewInvalidException(it) }
    }

    data class CitationRequest(val segmentId: String, val role: CitationRole) {
        init {
            if (!TSID.isValid(segmentId)) throw InvalidTsidException()
        }

        fun toCitation() = ReviewCitation(segmentId, role)
    }
}
