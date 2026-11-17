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
    val assignee: Assignee? = null,
    val due: LocalDate? = null,
    val decisions: List<ReviewDecision> = emptyList(),
    val topicOrdinal: Int? = null,
    val topicAgendaId: String? = null,
    val projectSelected: Boolean = false,
) {
    init {
        require(content.isNotEmpty()) { "검토 항목 내용이 비어 있습니다." }
        require(citations.distinct().size == citations.size) { "인용이 중복됩니다." }
        require(decisions.distinctBy { it.targetId }.size == decisions.size) { "같은 대상의 선택이 중복됩니다." }
    }

    fun isProjectIncluded() = included && (!requiresProjectSelection(kind) || projectSelected)

    companion object {
        fun requiresProjectSelection(kind: ProposalKind) =
            kind == ProposalKind.DECISION || kind == ProposalKind.ACTION_ITEM

        private val ASSIGNABLE = setOf(ProposalKind.ACTION_ITEM, ProposalKind.ISSUE, ProposalKind.QUESTION)

        const val FIRST_REVISION = 1L

        fun acceptsAssignee(kind: ProposalKind) = kind in ASSIGNABLE
    }
}

data class ReviewCitation(val segmentId: String, val role: CitationRole)

data class ReviewDecision(
    val targetId: String,
    val decision: MeetingSuggestionDecision,
    val taskChange: ReviewTaskChange? = null,
)

data class ReviewOriginalProposalRef(val proposalId: String, val revision: Long)
