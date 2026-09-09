package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind

data class MeetingReviewItem(
    val itemId: String,
    val revision: Long,
    val kind: ProposalKind,
    val content: String,
    val included: Boolean,
    val citations: List<ReviewCitation>,
    val originalProposalRef: ReviewOriginalProposalRef?,
    val authoredByUserId: String?,
    val edited: Boolean = false,
    val assigneeText: String? = null,
    val dueText: String? = null,
) {
    init {
        if (content.isBlank() || assigneeText?.isBlank() == true || dueText?.isBlank() == true ||
            citations.distinct().size != citations.size
        ) {
            throw MeetingReviewInvalidException()
        }
    }
}

data class ReviewCitation(val segmentId: String, val role: CitationRole)
data class ReviewOriginalProposalRef(val proposalId: String, val revision: Long)
