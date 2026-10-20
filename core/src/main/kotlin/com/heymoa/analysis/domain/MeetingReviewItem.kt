package com.heymoa.analysis.domain

import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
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
    /**
     * 그 주제가 노트 안건이면 안건 id. 만들 때만 정해진다. 재분석이 안건을 빼거나 더해 주제 번호가 밀려도 같은 안건에 붙도록
     * 번호 대신 이것으로 찾는다. 옛 요약(안건 확정 전)의 주제에는 없다.
     */
    val topicAgendaId: String? = null,
    /** 회의록 포함과 별개인 프로젝트 반영 선택입니다. 최종 검토 완료 때만 승인됩니다. */
    val projectSelected: Boolean = false,
) {
    init {
        // 사용자 입력은 DTO 가 먼저 막는다. 여기는 코드가 잘못 만든 항목을 잡는 가드다.
        // 내용은 원장(ProposalContent)과 같은 기준으로 빈 문자열만 거절한다. 공백만인 명제도 검토본에 실린다.
        require(content.isNotEmpty()) { "검토 항목 내용이 비어 있습니다." }
        require(citations.distinct().size == citations.size) { "인용이 중복됩니다." }
        require(decisions.distinctBy { it.targetId }.size == decisions.size) { "같은 대상의 선택이 중복됩니다." }
    }

    fun isProjectIncluded() = included && (!requiresProjectSelection(kind) || projectSelected)

    companion object {
        fun requiresProjectSelection(kind: ProposalKind) =
            kind == ProposalKind.DECISION || kind == ProposalKind.ACTION_ITEM

        private val ASSIGNABLE = setOf(ProposalKind.ACTION_ITEM, ProposalKind.ISSUE, ProposalKind.QUESTION)

        /** 사람이 새로 쓴 항목의 첫 판입니다. */
        const val FIRST_REVISION = 1L

        /** 누가 언제까지 풀지를 검토에서 정하는 kind. 이슈·질문은 할 일로 승격하지 않고 노드가 된 항목에 담당·기한을 둔다. */
        fun acceptsAssignee(kind: ProposalKind) = kind in ASSIGNABLE
    }
}

data class ReviewCitation(val segmentId: String, val role: CitationRole)

/** 제안은 callback 원문에만 있어 대상(대체는 노드, 할 일 변경은 할 일) ID 로 가리킨다. */
data class ReviewDecision(
    val targetId: String,
    val decision: MeetingSuggestionDecision,
    val taskChange: ReviewTaskChange? = null,
)

data class ReviewOriginalProposalRef(val proposalId: String, val revision: Long)
