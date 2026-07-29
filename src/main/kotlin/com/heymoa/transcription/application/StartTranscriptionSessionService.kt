package com.heymoa.transcription.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class StartTranscriptionSessionService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
    private val transcriptionProperties: TranscriptionProperties,
    private val eventPublisher: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: StartTranscriptionSessionCommand): TranscriptionSessionResult {
        val note = noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) throw MeetingAlreadyEndedException()
        note.meetingStartedById?.let {
            if (it != command.userId) throw NotMeetingStarterException()
        }
        val meetingStarts = note.meetingStartedById == null
        val now = clock.instant()
        transcriptionSessionRepository.findOpenByNoteIdForUpdate(command.noteId)?.let { open ->
            if (open.status == TranscriptionSessionStatus.READY && !open.readyExpiresAt.isAfter(now)) {
                open.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now)
                note.pauseMeeting()
                transcriptionSessionRepository.flush()
                log.info(
                    "만료된 전사 세션 정리: userId={}, noteId={}, sessionId={}, previousStatus={}, endReason={}",
                    command.userId,
                    command.noteId,
                    open.id,
                    TranscriptionSessionStatus.READY,
                    TranscriptionSessionEndReason.READY_TIMEOUT,
                )
            } else {
                throw ActiveTranscriptionSessionException()
            }
        }
        note.startMeetingBy(command.userId)
        val session = TranscriptionSession.create(
            command.noteId,
            now.plus(transcriptionProperties.readyTimeout),
        )
        val result = TranscriptionSessionResult.from(transcriptionSessionRepository.save(session))
        if (meetingStarts) eventPublisher.publishEvent(NoteMeetingStartedEvent(command.noteId))
        log.info(
            "전사 세션 생성 완료: userId={}, noteId={}, sessionId={}, readyExpiresAt={}",
            command.userId,
            command.noteId,
            result.sessionId,
            result.readyExpiresAt,
        )
        return result
    }
}
