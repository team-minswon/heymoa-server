package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingRecordItem
import com.heymoa.agentdelegation.application.dto.AgentMeetingReview
import com.heymoa.agentdelegation.application.dto.AgentRecordEvidence
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.springframework.stereotype.Component

@Component
class AgentMeetingRecordHandler(
    private val assignees: AssigneeHandler,
    private val segments: TranscriptSegmentRepository,
) {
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
                evidence = item.citations.mapNotNull { citation ->
                    atMs[citation.segmentId]?.let { AgentRecordEvidence(citation.segmentId, it, citation.role) }
                },
            )
        }
    }
}
