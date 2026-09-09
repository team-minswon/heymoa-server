package com.heymoa.analysis.domain

import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated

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
        // 내용은 원장(ProposalContent)과 같은 기준으로 빈 문자열만 거절한다. 공백만인 명제도 검토본에 실린다.
        require(content.isNotEmpty()) { "검토 항목 내용이 비어 있습니다." }
        require(assigneeText?.isBlank() != true) { "담당 원문이 비어 있습니다." }
        require(dueText?.isBlank() != true) { "기한 원문이 비어 있습니다." }
        require(citations.distinct().size == citations.size) { "인용이 중복됩니다." }
    }
}

@Embeddable
data class ReviewCitation(
    @Column(name = "segment_id", length = 13, nullable = false) val segmentId: String,
    @Enumerated(EnumType.STRING) @Column(name = "role", length = 16, nullable = false) val role: CitationRole,
)

@Embeddable
data class ReviewOriginalProposalRef(
    @Column(name = "proposal_id", length = 13) val proposalId: String,
    @Column(name = "proposal_revision") val revision: Long,
)
