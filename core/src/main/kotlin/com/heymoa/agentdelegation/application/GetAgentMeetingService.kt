package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingDetail
import com.heymoa.note.application.NoteDetailHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentMeetingService(
    private val scope: AgentMeetingScopeHandler,
    private val details: NoteDetailHandler,
    private val reviews: AgentMeetingReviewReader,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, meetingId: String): AgentMeetingDetail {
        val (note, project) = scope.requireNoteWithProject(userId, workspaceId, meetingId)
        return AgentMeetingDetail(details.read(note, project), reviews.read(meetingId).state)
    }
}
