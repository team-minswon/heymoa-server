package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.SpeakerLabelNotFoundException
import com.heymoa.diarization.domain.LabelAssignment
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.transcription.application.dto.NoteTranscript
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class AssignSpeakerLabelHandler(
    private val speakerTargets: SpeakerTargetHandler,
    private val assignmentRepository: SpeakerAssignmentRepository,
    private val segmentAssignmentRepository: SegmentSpeakerAssignmentRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun assign(
        userId: String,
        noteId: String,
        diarization: NoteTranscript.Diarization,
        label: String,
        assignment: LabelAssignment,
    ) {
        if (diarization.speakers.none { it.label == label }) throw SpeakerLabelNotFoundException()
        val participantId = when (assignment) {
            is LabelAssignment.To -> speakerTargets.participantIdOf(userId, noteId, assignment.target)
            LabelAssignment.NotAnAttendee -> null
        }

        val clearedOverrides = segmentAssignmentRepository.deleteByNoteIdAndSpeakerLabel(noteId, label)

        val existing = assignmentRepository.findByNoteIdAndSpeakerLabel(noteId, label)
        if (existing != null) {
            existing.assignTo(participantId, userId)
            assignmentRepository.save(existing)
        } else {
            assignmentRepository.save(SpeakerAssignment.create(noteId, label, participantId, userId))
        }

        log.info(
            "화자 연결 완료: noteId={}, label={}, participantId={}, clearedOverrides={}, userId={}",
            noteId,
            label,
            participantId,
            clearedOverrides,
            userId,
        )
    }
}
