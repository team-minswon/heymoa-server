package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingRecordItem
import com.heymoa.agentdelegation.application.dto.AgentMeetingReview
import com.heymoa.agentdelegation.application.dto.AgentRecordEvidence
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.springframework.stereotype.Component

/**
 * 승인된 검토본의 항목을 외부 에이전트에게 낼 회의록 항목으로 조립한다 — 담당 이름, 근거 발화의 시각, 프로젝트 반영 여부.
 * `get_meeting_record` 와 `search`(APP-1463)가 같이 써서 같은 항목이 두 도구에서 같은 모양으로 나간다.
 */
@Component
class AgentMeetingRecordHandler(
    private val assignees: AssigneeHandler,
    private val segments: TranscriptSegmentRepository,
) {
    /** [items] 는 [review] 의 회의록 항목(`recordItems`) 가운데 고른 것이다. 순서는 그대로다. */
    fun assemble(
        meetingId: String,
        review: AgentMeetingReview,
        items: List<MeetingReviewItem>,
    ): List<AgentMeetingRecordItem> {
        if (items.isEmpty()) return emptyList()
        val names = assignees.resolveOnNote(meetingId, items.mapNotNull { it.assignee })
        val atMs = segments.findAllByNoteIdAndIdIn(
            meetingId,
            items.flatMap { item ->
                item.citations.map { it.segmentId }
            },
        )
            .associate { requireNotNull(it.id) to it.startedAtMs }
        return items.map { item ->
            val inProject = item.isProjectIncluded()
            AgentMeetingRecordItem(
                item = item,
                inProject = inProject,
                projectItemId = when {
                    !inProject -> null
                    item.kind == ProposalKind.ACTION_ITEM -> review.taskIdOf(item.itemId)
                    else -> item.itemId
                },
                assignee = item.assignee?.let { names[it] },
                // 노트에 없는 발화(지워진 것)는 뺀다 — 근거로 따라갈 수 없는 ID 를 건네지 않는다
                evidence = item.citations.mapNotNull { citation ->
                    atMs[citation.segmentId]?.let { AgentRecordEvidence(citation.segmentId, it, citation.role) }
                },
            )
        }
    }
}
