package com.heymoa.transcription.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.exception.MeetingNotInProgressException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class StartTranscriptionSessionService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
    private val transcriptionProperties: TranscriptionProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: StartTranscriptionSessionCommand): TranscriptionSessionResult {
        val note = noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
        if (note.meetingStatus != MeetingStatus.IN_PROGRESS) {
            if (note.meetingStatus == MeetingStatus.ENDED) throw MeetingAlreadyEndedException()
            throw MeetingNotInProgressException() // PAUSED — resume 먼저
        }
        note.startMeetingBy(command.userId) // 최초면 시작자 기록, 아니면 시작자 검증 (403)
        val now = clock.instant()
        transcriptionSessionRepository.findOpenByNoteId(command.noteId)?.let { open ->
            if (open.status == TranscriptionSessionStatus.READY && !open.readyExpiresAt.isAfter(now)) {
                open.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now)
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
        val session = TranscriptionSession.create(
            command.noteId,
            now.plus(transcriptionProperties.readyTimeout),
        )
        val result = TranscriptionSessionResult.from(transcriptionSessionRepository.save(session))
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
