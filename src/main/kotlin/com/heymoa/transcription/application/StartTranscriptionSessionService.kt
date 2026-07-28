package com.heymoa.transcription.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.event.NoteMeetingStartedEvent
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
        // 종료된 회의는 다시 녹음하지 않는다. 그 외에는 몇 번이든 다시 시작할 수 있다 —
        // 쉬는 시간에 녹음만 껐다 켜는 것이 정상 흐름이다 (APP-218에서 PAUSED 폐기).
        if (note.meetingStatus == MeetingStatus.ENDED) throw MeetingAlreadyEndedException()
        val meetingStarts = note.meetingStartedById == null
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
