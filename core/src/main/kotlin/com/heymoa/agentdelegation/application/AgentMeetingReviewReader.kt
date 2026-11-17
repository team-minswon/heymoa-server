package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingReview
import com.heymoa.agentdelegation.application.dto.AgentMeetingReviewState
import com.heymoa.analysis.application.MeetingReviewRepository
import org.springframework.stereotype.Component

@Component
class AgentMeetingReviewReader(private val reviews: MeetingReviewRepository) {
    fun read(noteId: String): AgentMeetingReview {
        val review = reviews.findByNoteId(noteId)
        val state = when {
            review == null -> AgentMeetingReviewState.NONE
            review.approvalId == null -> AgentMeetingReviewState.PENDING
            else -> AgentMeetingReviewState.APPROVED
        }
        return AgentMeetingReview(state, review)
    }
}
