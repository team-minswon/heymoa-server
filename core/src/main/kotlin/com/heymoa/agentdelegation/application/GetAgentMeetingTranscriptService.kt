package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentTranscriptLine
import com.heymoa.agentdelegation.application.dto.AgentTranscriptPage
import com.heymoa.diarization.application.DiarizationViewHandler
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentMeetingTranscriptService(
    private val scope: AgentMeetingScopeHandler,
    private val transcripts: TranscriptQueryDao,
    private val participants: NoteParticipantHandler,
    private val diarization: DiarizationViewHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        meetingId: String,
        afterStartedAtMs: Long?,
        afterSequence: Long?,
    ): AgentTranscriptPage {
        val note = scope.requireNote(userId, workspaceId, meetingId)

        val page = transcripts.findAfter(meetingId, afterStartedAtMs ?: -1, afterSequence ?: -1, PAGE_SIZE + 1L)
        val names = participants.resolve(meetingId).associate { it.participantId to it.name }
        val labels = diarization.labelAssignments(meetingId)
        val lines = page.take(PAGE_SIZE).map {
            AgentTranscriptLine(it.segmentId, it.startedAtMs, it.sequence, speakerOf(it, labels, names), it.text)
        }
        return AgentTranscriptPage(meetingId, note.title, note.meetingStatus, lines, page.size > PAGE_SIZE)
    }

    companion object {
        const val PAGE_SIZE = 300

        fun speakerOf(
            segment: TranscriptSegmentProjection,
            labels: Map<String, String?>?,
            names: Map<String, String>,
        ): String? {
            segment.assignedParticipantId?.let { id -> names[id]?.let { return it } }
            val label = segment.speakerLabel ?: return null
            if (labels == null) return null
            return labels[label]?.let { names[it] } ?: "화자 $label"
        }
    }
}
