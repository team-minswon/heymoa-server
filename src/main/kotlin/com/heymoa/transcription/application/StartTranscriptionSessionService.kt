package com.heymoa.transcription.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.common.infra.persistence.DbConstraint
import com.heymoa.common.infra.persistence.DbConstraint.Companion.violates
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.dto.StartedTranscriptionSession
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.application.exception.RecorderDisconnectedException
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@Service
class StartTranscriptionSessionService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
    private val transcriptionProperties: TranscriptionProperties,
    private val eventPublisher: ApplicationEventPublisher,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val openSessionCleanupHandler: OpenTranscriptionSessionCleanupHandler,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(command: StartTranscriptionSessionCommand): StartedTranscriptionSession {
        // 버려진 세션을 봉인하기 전에 S3 를 맞춘다. S3 호출이라 잠그는 트랜잭션 밖이고, 멤버가 아니면 부르지 않는다
        noteAccessHandler.requireNoteMember(command.userId, command.noteId)
        openSessionCleanupHandler.reconcileStreamlessSession(command.noteId, caller = "start")
        return requireNotNull(transactionTemplate.execute { start(command) })
    }

    private fun start(command: StartTranscriptionSessionCommand): StartedTranscriptionSession {
        val note = noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) throw MeetingAlreadyEndedException()
        // 시작·재개를 시작자로 제한하지 않는다. 둘이 동시에 눌러도 노트 잠금과 열린 세션 유일 제약이
        // 둘째를 「이미 녹음 중」으로 막는다 — 그것이 사용자에게 사실인 말이다.
        val meetingStarts = note.meetingStartedById == null
        val now = clock.instant()
        val open = transcriptionSessionRepository.findOpenByNoteIdForUpdate(command.noteId)
        // 같은 사람의 READY 는 아직 소리가 없으니 그대로 준다. ACTIVE 는 돌려주지 않는다 — 시작은 늘 새 캡처 시계
        // (조각 번호 0, 새 AudioContext)라 이어 붙이면 번호가 확정분 아래로 버려지고 캡처 좌표가 옛 소리와 겹친다.
        // 끊긴 녹음을 잇는 길은 같은 세션으로의 부착(STOMP)이다.
        if (open != null && open.startedByUserId == command.userId && open.status == TranscriptionSessionStatus.READY &&
            !open.isReadyExpired(now)
        ) {
            log.info(
                "열린 전사 세션을 다시 돌려줍니다: userId={}, noteId={}, sessionId={}, status={}",
                command.userId,
                command.noteId,
                open.id,
                open.status,
            )
            return StartedTranscriptionSession(TranscriptionSessionResult.from(open), created = false)
        }
        // 남이 버린 세션은 여기서 걷는다. 워치독도 같은 판정으로 닫지만 주기가 있어서, 누가 바로 시작하면
        // 이 자리가 먼저 걷는다.
        open?.let {
            val previousStatus = it.status
            val reason = when {
                it.isReadyExpired(now) -> TranscriptionSessionEndReason.READY_TIMEOUT

                it.isAbandoned(now, transcriptionProperties.watchdog.abandonAfter) ->
                    TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT

                // 자기 세션은 재개 창을 기다리지 않는다. 리스가 살아 있어도 그 세션을 연 탭이 다시 누른 것이면 그 탭은
                // 이미 떠났다 — detach 는 리스를 안 지워서, 기다리면 새로고침 뒤 10~15초 동안 409 다 (D-16)
                it.startedByUserId == command.userId &&
                    (!it.leaseHeld(now) || it.openedBy(command.clientInstanceId)) ->
                    TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT

                // 남의 녹음인데 그 기기가 끊겨 있다. 워치독이 곧 닫는다 — 「녹음 중」과 화면이 할 말이 다르다
                it.status == TranscriptionSessionStatus.ACTIVE && !it.leaseHeld(now) ->
                    throw RecorderDisconnectedException()

                else -> throw ActiveTranscriptionSessionException()
            }
            interruptHandler.interrupt(note, it, reason, now)
            transcriptionSessionRepository.flush()
            log.info(
                "버려진 전사 세션 정리: userId={}, noteId={}, sessionId={}, previousStatus={}, endReason={}, " +
                    "clientInstanceId={}, sameClient={}",
                command.userId,
                command.noteId,
                it.id,
                previousStatus,
                reason,
                command.clientInstanceId,
                it.openedBy(command.clientInstanceId),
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
        return StartedTranscriptionSession(result, created = true)
    }
}
