package com.heymoa.analysis.domain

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
        // 사용자 입력은 DTO 가 먼저 막는다. 여기는 코드가 잘못 만든 항목을 잡는 가드다.
        require(content.isNotBlank()) { "검토 항목 내용이 비어 있습니다." }
        require(assigneeText?.isBlank() != true) { "담당 원문이 비어 있습니다." }
        require(dueText?.isBlank() != true) { "기한 원문이 비어 있습니다." }
        require(citations.distinct().size == citations.size) { "인용이 중복됩니다." }
    }
}

data class ReviewCitation(val segmentId: String, val role: CitationRole)
data class ReviewOriginalProposalRef(val proposalId: String, val revision: Long)
