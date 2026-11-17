package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.SpeakerAssignmentCommand
import com.heymoa.diarization.application.exception.DiarizationNotMappedException
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.NoteTranscript
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AssignNoteSpeakersService(
    private val noteAccessHandler: NoteAccessHandler,
    private val assignSpeakerLabel: AssignSpeakerLabelHandler,
    private val diarizationView: DiarizationViewHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        assignments: List<SpeakerAssignmentCommand>,
    ): NoteTranscript.Diarization {
        noteAccessHandler.requireNoteProjectForUpdate(userId, noteId)

        val diarization = diarizationView.of(noteId)
        if (diarization.status != NoteTranscript.Diarization.Status.MAPPED) {
            throw DiarizationNotMappedException()
        }
        assignments.forEach {
            assignSpeakerLabel.assign(
                userId = userId,
                noteId = noteId,
                diarization = diarization,
                label = it.label,
                assignment = it.assignment,
            )
        }
        log.info("화자 일괄 연결 완료: noteId={}, count={}, userId={}", noteId, assignments.size, userId)
        return diarizationView.of(noteId)
    }
}
