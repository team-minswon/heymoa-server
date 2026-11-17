package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.DiarizationNotMappedException
import com.heymoa.diarization.domain.LabelAssignment
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.NoteTranscript
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AssignNoteSpeakerService(
    private val noteAccessHandler: NoteAccessHandler,
    private val assignSpeakerLabel: AssignSpeakerLabelHandler,
    private val diarizationView: DiarizationViewHandler,
) {
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        label: String,
        assignment: LabelAssignment,
    ): NoteTranscript.Diarization {
        noteAccessHandler.requireNoteProjectForUpdate(userId, noteId)

        val diarization = diarizationView.of(noteId)
        if (diarization.status != NoteTranscript.Diarization.Status.MAPPED) {
            throw DiarizationNotMappedException()
        }
        assignSpeakerLabel.assign(
            userId = userId,
            noteId = noteId,
            diarization = diarization,
            label = label,
            assignment = assignment,
        )
        return diarizationView.of(noteId)
    }
}
