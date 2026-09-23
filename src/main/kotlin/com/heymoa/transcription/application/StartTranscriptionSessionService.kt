package com.heymoa.transcription.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.common.infra.persistence.DbConstraint
import com.heymoa.common.infra.persistence.DbConstraint.Companion.violates
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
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
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: StartTranscriptionSessionCommand): TranscriptionSessionResult {
        val note = noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) throw MeetingAlreadyEndedException()
        // 시작·재개를 시작자로 제한하지 않는다. 둘이 동시에 눌러도 아래 열린 세션 유일 제약이
        // 둘째를 「이미 녹음 중」으로 막는다 — 그것이 사용자에게 사실인 말이다.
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
            interruptHandler.interrupt(note, open, reason, now)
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
            command.userId,
            now.plus(transcriptionProperties.readyTimeout),
        )
        val saved = try {
            transcriptionSessionRepository.save(session).also { transcriptionSessionRepository.flush() }
        } catch (e: DataIntegrityViolationException) {
            // 같은 노트에 시작 둘이 동시에 오면 위의 조회가 둘 다 빈손일 수 있다. 둘째의 INSERT 가
            // 열린 세션 유일 제약에 걸린다 — 「이미 있다」이지 서버 고장이 아니다. flush 를 여기서
            // 하는 이유는 INSERT 를 커밋까지 미루면 이 catch 가 못 잡기 때문이다.
            if (e.violates(DbConstraint.TRANSCRIPTION_SESSION_OPEN)) {
                throw ActiveTranscriptionSessionException(cause = e)
            }
            throw e
        }
        val result = TranscriptionSessionResult.from(saved)
        if (meetingStarts) {
            // 아직 마이크가 안 붙었다 — `meetingStartedAt` 은 세션이 활성화될 때 찍힌다.
            // 그래서 이 이벤트의 시계 값은 전부 비어 있는 것이 사실이다.
            eventPublisher.publishEvent(
                NoteMeetingStartedEvent(
                    command.noteId,
                    note.meetingStatus,
                    note.meetingStartedAt,
                    recordedDurationMs = 0,
                    activeSessionStartedAt = null,
                ),
            )
        }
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
