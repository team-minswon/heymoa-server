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
        // 조각이 끊긴 지 오래된 세션도 여기서 걷는다. 기동 복구가 열린 세션을 전부 닫던 자리를
        // 대신하는 갈래다 — 그쪽은 남의 인스턴스 것까지 죽여서 지웠다. 워치독도 같은 판정으로
        // 닫지만 주기가 있어서, 사용자가 바로 다시 시작할 때는 이 자리가 먼저 걷는다.
        val staleDeadline = now.minus(transcriptionProperties.watchdog.staleAfter)
        transcriptionSessionRepository.findOpenByNoteIdForUpdate(command.noteId)?.let { open ->
            val previousStatus = open.status
            val reason = when {
                open.isReadyExpired(now) -> TranscriptionSessionEndReason.READY_TIMEOUT
                open.isStale(staleDeadline) -> TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
                else -> throw ActiveTranscriptionSessionException()
            }
            open.interrupt(reason, now)
            note.pauseMeeting()
            transcriptionSessionRepository.flush()
            log.info(
                "만료된 전사 세션 정리: userId={}, noteId={}, sessionId={}, previousStatus={}, endReason={}",
                command.userId,
                command.noteId,
                open.id,
                previousStatus,
                reason,
            )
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
