package com.heymoa.agentdelegation.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.domain.CitationRole

enum class AgentMeetingReviewState {
    NONE,

    PENDING,

    APPROVED,
}

class AgentMeetingReview(val state: AgentMeetingReviewState, private val review: MeetingReview?) {
    val revision: Long? get() = review?.revision

    val recordItems: List<MeetingReviewItem> = review
        ?.takeIf { state == AgentMeetingReviewState.APPROVED }
        ?.items
        ?.filter { it.included }
        .orEmpty()

    private val recordIds = recordItems.map { it.itemId }.toSet()

    private val recordByProposal = recordItems
        .mapNotNull { item -> item.originalProposalRef?.let { it.proposalId to item.itemId } }
        .toMap()

    fun taskIdOf(itemId: String): String? = review?.itemRecords?.firstOrNull { it.itemId == itemId }?.taskId

    fun readableItemIds(itemIds: List<String>): List<String> = itemIds.filter { it in recordIds }

    fun readableItemIdsOfProposals(proposalIds: List<String>): List<String> =
        proposalIds.mapNotNull { recordByProposal[it] }.distinct()
}

data class AgentMeetingDetail(val note: NoteResult, val review: AgentMeetingReviewState)

data class AgentRecordEvidence(val segmentId: String, val atMs: Long, val role: CitationRole)

data class AgentMeetingRecordItem(
    val item: MeetingReviewItem,
    val inProject: Boolean,
    val projectItemId: String?,
    val assignee: ResolvedAssignee?,
    val evidence: List<AgentRecordEvidence>,
)

data class AgentMeetingRecordPage(
    val meetingId: String,
    val title: String,
    val status: MeetingStatus,
    val review: AgentMeetingReviewState,
    val revision: Long?,
    val items: List<AgentMeetingRecordItem>,
    val hasMore: Boolean,
)

data class AgentSentence(val text: String, val itemIds: List<String>)

data class AgentAgendaSection(
    val agendaId: String?,
    val title: String,
    val completed: Boolean,
    val summary: String?,
    val description: List<AgentSentence>,
    val conclusions: List<AgentSentence>,
    val openItems: List<AgentSentence>,
)

data class AgentMeetingSummary(
    val status: MeetingReviewSummaryStatus,
    val review: AgentMeetingReviewState,
    val headline: String?,
    val lead: List<String>,
    val topics: List<AgentAgendaSection>,
)

data class AgentMeetingAgendas(val review: AgentMeetingReviewState, val agendas: List<AgentAgendaSection>)
