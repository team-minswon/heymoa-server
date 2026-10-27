package com.heymoa.agentdelegation.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.domain.CitationRole

/** 외부 에이전트에게 보이는 회의 검토 상태. 화면에는 같은 판정이 없다 — 화면은 검토본을 통째로 준다. */
enum class AgentMeetingReviewState {
    /** 검토본이 없다. 회의 중이거나 분석 전이다. */
    NONE,

    /** 검토본이 있고 아직 승인되지 않았다. 항목은 바뀔 수 있다. */
    PENDING,

    /** 승인됐다. 검토본은 승인 뒤 바뀌지 않는다. */
    APPROVED,
}

/**
 * 회의 하나의 검토 상태와, 외부 에이전트에게 낼 수 있는 검토 항목. **승인된 검토본의 회의록 포함(`included`) 항목만** 낸다 —
 * 항목은 사람이 확인한 사실(`REVIEWED`)로 나가므로 승인 전에는 비어 있다. 요약·안건 문장의 근거 ID 도 이 항목으로만 거른다.
 */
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

    /** 확정 때 이 항목에서 만들어진 프로젝트 할 일. 할 일로 승격되지 않았으면 null 이다. */
    fun taskIdOf(itemId: String): String? = review?.itemRecords?.firstOrNull { it.itemId == itemId }?.taskId

    /** [itemIds] 가운데 외부 에이전트가 `get_meeting_record` 로 읽을 수 있는 것만. 순서는 그대로다. */
    fun readableItemIds(itemIds: List<String>): List<String> = itemIds.filter { it in recordIds }

    /** 명제 ID 를 그 명제에서 온 검토 항목 ID 로 바꾼다. 읽을 수 없는 항목은 빠진다(요약 조립과 같은 대응). */
    fun readableItemIdsOfProposals(proposalIds: List<String>): List<String> =
        proposalIds.mapNotNull { recordByProposal[it] }.distinct()
}

/** `get_meeting` 의 결과. 노트 상세는 화면 노트 상세와 같은 조립이다. */
data class AgentMeetingDetail(val note: NoteResult, val review: AgentMeetingReviewState)

/** 회의록 항목의 근거 발화. 원문은 싣지 않는다 — `get_meeting_transcript(fromMs)` 로 읽는다. */
data class AgentRecordEvidence(val segmentId: String, val atMs: Long, val role: CitationRole)

/**
 * 회의록 항목 하나. [inProject] 는 프로젝트 기억에 반영됐는가(`isProjectIncluded`)이고, [projectItemId] 는 반영됐을 때
 * `get_project_item` 에 넘길 ID 다 — 할 일은 확정이 만든 프로젝트 할 일, 그 밖은 같은 ID 의 지식 노드다.
 */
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

/** AI 가 쓴 문장 하나와 그 근거 항목. [itemIds] 는 승인 뒤 `get_meeting_record` 로 읽을 수 있는 항목만이다. */
data class AgentSentence(val text: String, val itemIds: List<String>)

/** 요약의 주제 또는 노트 안건 하나. 옛 요약의 주제는 [agendaId] 가 없다. */
data class AgentAgendaSection(
    val agendaId: String?,
    val title: String,
    val completed: Boolean,
    val summary: String?,
    val description: List<AgentSentence>,
    val conclusions: List<AgentSentence>,
    val openItems: List<AgentSentence>,
)

/** `get_meeting_summary` 의 결과. 성공이 아니면 헤드라인·리드·주제가 비어 있다. */
data class AgentMeetingSummary(
    val status: MeetingReviewSummaryStatus,
    val review: AgentMeetingReviewState,
    val headline: String?,
    val lead: List<String>,
    val topics: List<AgentAgendaSection>,
)

/** `list_meeting_agendas` 의 결과. 회의 중과 회의 뒤가 같은 모양이다. */
data class AgentMeetingAgendas(val review: AgentMeetingReviewState, val agendas: List<AgentAgendaSection>)
