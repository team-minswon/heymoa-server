package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentScreen
import com.heymoa.agentdelegation.application.dto.AgentScreenRequest
import com.heymoa.agentdelegation.application.dto.AgentScreenResult
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ResolveAgentScreenService(
    private val scope: AgentMeetingScopeHandler,
    private val segments: TranscriptSegmentRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, request: AgentScreenRequest): AgentScreenResult {
        if (request.screen == AgentScreen.NEW_MEETING) {
            val projectId = requireNotNull(request.projectId)
            scope.requireProject(userId, workspaceId, projectId)
            return AgentScreenResult.Ready(projectId, null, null)
        }
        val note = scope.requireNote(userId, workspaceId, requireNotNull(request.meetingId))
        val noteId = requireNotNull(note.id)
        return when (request.screen) {
            AgentScreen.LIVE_MEETING ->
                if (note.meetingStatus in LIVE) {
                    AgentScreenResult.Ready(note.projectId, noteId, null)
                } else {
                    AgentScreenResult.Unavailable(note.meetingStatus)
                }

            AgentScreen.REVIEW ->
                if (note.meetingStatus == MeetingStatus.ENDED) {
                    AgentScreenResult.Ready(note.projectId, noteId, null)
                } else {
                    AgentScreenResult.Unavailable(note.meetingStatus)
                }

            AgentScreen.EVIDENCE -> {
                val segmentId = requireNotNull(request.evidenceId)
                if (!segments.existsByIdAndNoteId(segmentId, noteId)) throw NoteNotFoundException()
                AgentScreenResult.Ready(note.projectId, noteId, segmentId)
            }

            AgentScreen.NEW_MEETING -> error("위에서 처리했다")
        }
    }

    private companion object {
        val LIVE = setOf(MeetingStatus.IN_PROGRESS, MeetingStatus.PAUSED)
    }
}
