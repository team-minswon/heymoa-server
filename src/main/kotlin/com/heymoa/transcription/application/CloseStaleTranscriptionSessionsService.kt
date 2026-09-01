package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 조각이 끊긴 채 열려 있는 세션을 닫는다 (APP-417).
 *
 * **없으면 노트가 잠긴다.** 노트북이 잠들거나 폰이 백그라운드로 가면 소켓은 살아 있는데 조각만
 * 안 온다. 그러면 세션이 `ACTIVE` 로 남고, 노트당 열린 세션은 하나이며 새 세션은 `READY` 여야
 * 하므로 **사용자가 돌아와도 다시 시작을 못 한다.** 서버 재시작이나 회의 종료 전까지 잠긴다.
 *
 * 다른 정리 경로가 이 경우를 못 잡는다.
 *
 * ```
 * STOMP 소켓 끊김   → disconnect 이벤트                소켓이 살아 있으면 안 온다
 * 회의 종료         → OpenTranscriptionSessionCleanup  사용자가 눌러야 한다
 * 다시 시작         → StartTranscriptionSession        사용자가 눌러야 한다
 * ```
 *
 * **아무도 안 누를 때 세션을 닫는 유일한 자리다.** 기동할 때 열린 세션을 전부 닫던 경로가
 * 있었지만, 인스턴스가 둘이 되면 남의 세션까지 죽여서 지웠다(APP-531).
 *
 * 닫은 세션은 **항상 `TRUNCATED`** 다 — `stop` 을 못 받았다는 뜻이기 때문이다. 받았으면 정상
 * 종료 경로가 먼저 닫았을 것이다.
 */
@Service
class CloseStaleTranscriptionSessionsService(
    private val sessionRepository: TranscriptionSessionRepository,
    private val noteRepository: NoteRepository,
    private val properties: TranscriptionProperties,
    private val clock: Clock,
    private val eventPublisher: org.springframework.context.ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke() {
        val now = clock.instant()
        val deadline = now.minus(properties.watchdog.staleAfter)
        // **회의 id 순으로 돈다.** 한 트랜잭션에서 회의를 여럿 잠그는 자리라, 순서가 없으면
        // 같은 회의 둘을 다른 순서로 잡는 다른 경로(연동)와 서로 물린다. 조회가 순서를
        // 보장하지 않으므로 여기서 정렬한다 — 전역 순서는 한 곳만 지켜서는 성립하지 않는다.
        val stale = sessionRepository.findActiveStale(deadline).sortedBy { it.noteId }
        stale.forEach { snapshot ->
            val sessionId = requireNotNull(snapshot.id)
            val note = noteRepository.findByIdForUpdate(snapshot.noteId) ?: return@forEach
            val session = sessionRepository.findByIdForUpdate(sessionId) ?: return@forEach
            // 잡은 사이에 정상 종료가 먼저 닫았을 수 있다
            if (session.status != TranscriptionSessionStatus.ACTIVE) return@forEach
            if (note.meetingStatus == MeetingStatus.ENDED) return@forEach
            // **stale 판정도 잠금 아래에서 다시 한다.** 목록은 잠그기 전에 떴다 — 그 사이
            // 클라이언트가 돌아와 청크를 보내면 `lastChunkAt` 이 갱신되는데, 상태만 다시 보면
            // 여전히 `ACTIVE` 라 **정상 녹음을 끊는다.** 잠글 것이 많을수록 이 창이 넓어진다.
            // 조회의 `coalesce(lastChunkAt, startedAt) < deadline` 과 같은 식이어야 한다.
            val lastSignal = session.lastChunkAt ?: session.startedAt
            if (lastSignal == null || !lastSignal.isBefore(deadline)) return@forEach

            session.interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, now)
            note.pauseMeeting()
            // stop 을 못 받았으므로 끝을 못 받은 것이다
            note.seal(RecordingSeal.TRUNCATED)
            eventPublisher.publishEvent(NoteRecordingStoppedEvent(session.noteId, sessionId))
            log.warn(
                "조각이 끊긴 전사 세션을 닫습니다: sessionId={}, noteId={}, lastChunkAt={}, staleAfter={}",
                sessionId,
                session.noteId,
                session.lastChunkAt,
                properties.watchdog.staleAfter,
            )
        }
    }
}
