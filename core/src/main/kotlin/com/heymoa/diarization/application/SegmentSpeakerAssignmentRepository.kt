package com.heymoa.diarization.application

import com.heymoa.diarization.domain.SegmentSpeakerAssignment

interface SegmentSpeakerAssignmentRepository {
    fun save(assignment: SegmentSpeakerAssignment): SegmentSpeakerAssignment

    fun findBySegmentId(segmentId: String): SegmentSpeakerAssignment?

    fun delete(assignment: SegmentSpeakerAssignment)

    fun repointParticipant(fromParticipantId: String, toParticipantId: String): Long

    fun deleteByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): Long
}
