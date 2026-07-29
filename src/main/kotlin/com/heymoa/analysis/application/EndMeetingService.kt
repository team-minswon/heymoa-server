package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class EndMeetingService(
    private val noteAccessHandler: NoteAccessHandler,
    private val openSessionCleanupHandler: OpenTranscriptionSessionCleanupHandler,
    private val analysisJobRepository: AnalysisJobRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): AnalysisJobResult {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) {
            throw MeetingAlreadyEndedException()
        }
        if (note.meetingStatus == MeetingStatus.NOT_STARTED) {
            throw MeetingNotStartedException()
        }
        openSessionCleanupHandler.interruptOpenSession(noteId, TranscriptionSessionEndReason.MEETING_ENDED)
        note.endMeetingBy(userId)
        val job = analysisJobRepository.save(AnalysisJob.create(noteId))
        eventPublisher.publishEvent(NoteMeetingEndedEvent(noteId))
        return AnalysisJobResult.from(job)
    }
}
