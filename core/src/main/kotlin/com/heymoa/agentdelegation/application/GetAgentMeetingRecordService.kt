package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingRecordItem
import com.heymoa.agentdelegation.application.dto.AgentMeetingRecordPage
import com.heymoa.agentdelegation.application.dto.AgentMeetingReviewState
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.shared.domain.ProposalKind
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentMeetingRecordService(
    private val scope: AgentMeetingScopeHandler,
    private val reviews: AgentMeetingReviewReader,
    private val records: AgentMeetingRecordHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, meetingId: String, query: Query): AgentMeetingRecordPage {
        val note = scope.requireNote(userId, workspaceId, meetingId)
        val review = reviews.read(meetingId)
        fun page(items: List<AgentMeetingRecordItem>, hasMore: Boolean) = AgentMeetingRecordPage(
            meetingId,
            note.title,
            note.meetingStatus,
            review.state,
            review.revision,
            items,
            hasMore,
        )

        if (review.state != AgentMeetingReviewState.APPROVED) {
            if (query.afterItemId != null) throw ProjectKnowledgePageInvalidException()
            return page(emptyList(), false)
        }
        val matching = review.recordItems.filter { item ->
            (query.kind == null || item.kind == query.kind) &&
                (query.inProject == null || item.isProjectIncluded() == query.inProject)
        }
        val start = query.afterItemId?.let { after ->
            if (query.afterRevision != review.revision) throw ProjectKnowledgePageInvalidException()
            matching.indexOfFirst { it.itemId == after }.takeIf { it >= 0 }?.plus(1)
                ?: throw ProjectKnowledgePageInvalidException()
        } ?: 0
        val slice = matching.drop(start).take(query.limit)

        val items = records.assemble(meetingId, review, slice)
        return page(items, matching.size > start + slice.size)
    }

    data class Query(
        val kind: ProposalKind?,
        val inProject: Boolean?,
        val limit: Int,
        val afterRevision: Long? = null,
        val afterItemId: String? = null,
    )
}
