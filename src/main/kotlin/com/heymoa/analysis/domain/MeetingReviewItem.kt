package com.heymoa.analysis.domain

import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import java.time.LocalDate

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
    /** 담당·기한을 받는 kind 의 항목만 가진다([acceptsAssignee]). 회의 라벨은 저장 때 풀지 않는다. */
    val assignee: Assignee? = null,
    val due: LocalDate? = null,
    /** 이 항목에 붙은 분석 제안에 사람이 고른 선택. 대상 ID 순이다. */
    val decisions: List<ReviewDecision> = emptyList(),
    /** 사람이 주제 안에서 추가한 항목의 소속 주제 번호(SUMMARY 클러스터 `ordinal`). 만들 때만 정해진다. */
    val topicOrdinal: Int? = null,
) {
    init {
        // 사용자 입력은 DTO 가 먼저 막는다. 여기는 코드가 잘못 만든 항목을 잡는 가드다.
        // 내용은 원장(ProposalContent)과 같은 기준으로 빈 문자열만 거절한다. 공백만인 명제도 검토본에 실린다.
        require(content.isNotEmpty()) { "검토 항목 내용이 비어 있습니다." }
        require(citations.distinct().size == citations.size) { "인용이 중복됩니다." }
        require(decisions.distinctBy { it.targetId }.size == decisions.size) { "같은 대상의 선택이 중복됩니다." }
    }

    companion object {
        private val ASSIGNABLE = setOf(ProposalKind.ACTION_ITEM, ProposalKind.ISSUE, ProposalKind.QUESTION)

        /** 누가 언제까지 풀지를 검토에서 정하는 kind. 이슈·질문은 할 일로 승격하지 않고 노드가 된 항목에 담당·기한을 둔다. */
        fun acceptsAssignee(kind: ProposalKind) = kind in ASSIGNABLE
    }
}

@Embeddable
data class ReviewCitation(
    @Column(name = "segment_id", length = 13, nullable = false) val segmentId: String,
    @Enumerated(EnumType.STRING) @Column(name = "role", length = 16, nullable = false) val role: CitationRole,
)

/** 제안은 callback 원문에만 있어 대상(대체는 노드, 할 일 변경은 할 일) ID 로 가리킨다. */
@Embeddable
data class ReviewDecision(
    @Column(name = "target_id", length = 13, nullable = false) val targetId: String,
    @Enumerated(EnumType.STRING) @Column(name = "decision", length = 16, nullable = false)
    val decision: MeetingSuggestionDecision,
)

@Embeddable
data class ReviewOriginalProposalRef(
    @Column(name = "proposal_id", length = 13) val proposalId: String,
    @Column(name = "proposal_revision") val revision: Long,
)
