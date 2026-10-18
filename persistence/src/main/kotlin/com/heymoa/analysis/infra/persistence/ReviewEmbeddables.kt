package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewDecision
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.shared.domain.CitationRole
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated

/** 검토 항목 인용의 JPA 매핑. 도메인 값은 [ReviewCitation] 이다. */
@Embeddable
data class ReviewCitationEmbeddable(
    @Column(name = "segment_id", length = 13, nullable = false) val segmentId: String,
    @Enumerated(EnumType.STRING) @Column(name = "role", length = 16, nullable = false) val role: CitationRole,
) {
    fun toDomain() = ReviewCitation(segmentId, role)

    companion object {
        fun from(citation: ReviewCitation) = ReviewCitationEmbeddable(citation.segmentId, citation.role)
    }
}

/** 검토 항목에 사람이 고른 선택의 JPA 매핑. 도메인 값은 [ReviewDecision] 이다. */
@Embeddable
data class ReviewDecisionEmbeddable(
    @Column(name = "target_id", length = 13, nullable = false) val targetId: String,
    @Enumerated(EnumType.STRING) @Column(name = "decision", length = 16, nullable = false)
    val decision: MeetingSuggestionDecision,
    @Embedded val taskChange: ReviewTaskChangeEmbeddable? = null,
) {
    fun toDomain() = ReviewDecision(targetId, decision, taskChange?.toDomain())

    companion object {
        fun from(decision: ReviewDecision) = ReviewDecisionEmbeddable(
            decision.targetId,
            decision.decision,
            decision.taskChange?.let(ReviewTaskChangeEmbeddable::from),
        )
    }
}

/** 검토 항목이 기억한 원장 명제와 판의 JPA 매핑. 도메인 값은 [ReviewOriginalProposalRef] 이다. */
@Embeddable
data class ReviewOriginalProposalRefEmbeddable(
    @Column(name = "proposal_id", length = 13) val proposalId: String,
    @Column(name = "proposal_revision") val revision: Long,
) {
    fun toDomain() = ReviewOriginalProposalRef(proposalId, revision)

    companion object {
        fun from(ref: ReviewOriginalProposalRef) = ReviewOriginalProposalRefEmbeddable(ref.proposalId, ref.revision)
    }
}
