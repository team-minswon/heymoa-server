package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentSpeaker
import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.heymoa.diarization.application.DiarizationViewHandler
import com.heymoa.note.application.NoteParticipantHandler
import org.springframework.stereotype.Component

@Component
class AgentSpeakerHandler(
    private val diarization: DiarizationViewHandler,
    private val participants: NoteParticipantHandler,
) {
    fun read(noteId: String, segments: List<InternalTranscriptSegmentProjection>): Map<String, AgentSpeaker> {
        if (segments.isEmpty()) return emptyMap()
        val labels = segments.mapNotNull { it.speakerLabel }.toSet()
        val assignments = if (labels.isEmpty()) emptyMap() else diarization.labelAssignments(noteId, labels).orEmpty()
        val ids = (segments.mapNotNull { it.assignedParticipantId } + assignments.values.filterNotNull()).toSet()
        val people = if (ids.isEmpty()) {
            emptyMap()
        } else {
            participants.resolve(noteId, ids).associateBy {
                it.participantId
            }
        }
        return segments.associate { segment ->
            val person = people[segment.assignedParticipantId] ?: people[assignments[segment.speakerLabel]]
            segment.segmentId to
                AgentSpeaker(segment.speakerLabel, person?.participantId, person?.userId, person?.guestId, person?.name)
        }
    }
}
