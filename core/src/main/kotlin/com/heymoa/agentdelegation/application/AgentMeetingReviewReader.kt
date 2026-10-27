package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingReview
import com.heymoa.agentdelegation.application.dto.AgentMeetingReviewState
import com.heymoa.analysis.application.MeetingReviewRepository
import org.springframework.stereotype.Component

/** 외부 에이전트가 보는 회의 검토 상태를 한곳에서 정한다. 회의 상세·항목·요약·안건이 같은 판정을 쓴다. */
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
