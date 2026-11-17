package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.AssignedSpeakerProjection
import com.heymoa.diarization.domain.SpeakerAssignment

interface SpeakerAssignmentRepository {
    fun save(assignment: SpeakerAssignment): SpeakerAssignment

    fun findByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): SpeakerAssignment?

    fun repointParticipant(fromParticipantId: String, toParticipantId: String): Long

    fun findAssignedByNoteId(noteId: String, labels: Set<String>? = null): List<AssignedSpeakerProjection>
}
