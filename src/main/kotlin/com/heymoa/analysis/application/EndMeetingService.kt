package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class EndMeetingService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val analysisJobRepository: AnalysisJobRepository,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): AnalysisJobResult {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) {
            throw MeetingAlreadyEndedException()
        }
        transcriptionSessionRepository.findOpenByNoteIdForUpdate(noteId)?.let { open ->
            if (open.status == TranscriptionSessionStatus.ACTIVE) {
                throw ActiveTranscriptionSessionException()
            }
            open.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, clock.instant())
        }
        note.endMeetingBy(userId)
        val job = analysisJobRepository.save(AnalysisJob.create(noteId))
        return AnalysisJobResult.from(job)
    }
}
