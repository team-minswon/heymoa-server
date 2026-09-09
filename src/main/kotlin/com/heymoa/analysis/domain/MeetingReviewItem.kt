package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.common.domain.reject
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
        reject(
            "내용 공백" to content.isBlank(),
            "담당 공백" to (assigneeText?.isBlank() == true),
            "기한 공백" to (dueText?.isBlank() == true),
            "인용 중복" to (citations.distinct().size != citations.size),
        ) { MeetingReviewInvalidException(it) }
    }
}

data class ReviewCitation(val segmentId: String, val role: CitationRole)
data class ReviewOriginalProposalRef(val proposalId: String, val revision: Long)
