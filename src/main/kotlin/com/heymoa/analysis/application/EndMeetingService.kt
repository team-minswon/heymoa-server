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
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class EndMeetingService(
    private val noteAccessHandler: NoteAccessHandler,
    private val openSessionCleanupHandler: OpenTranscriptionSessionCleanupHandler,
    private val analysisJobRepository: AnalysisJobRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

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
        note.endMeetingBy(userId, clock.instant())
        val job = analysisJobRepository.save(AnalysisJob.create(noteId))
        eventPublisher.publishEvent(NoteMeetingEndedEvent(noteId))
        log.info("회의 종료·분석 접수: userId={}, noteId={}, analysisId={}", userId, noteId, job.id)
        return AnalysisJobResult.from(job)
    }
}
