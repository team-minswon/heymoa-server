package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 부착 없이 버려진 세션과 만료된 READY 세션을 닫는다.
 *
 * 연결이 끊겨도 세션은 ACTIVE 로 남는다 — 브라우저가 같은 세션에 다시 붙어 버퍼의 소리를 이어 보내야 하기
 * 때문이다. 그래서 아무도 안 돌아오는 세션을 닫는 자리가 여기 하나다. 리스가 끝난 뒤 `abandonAfter` 가 지나면
 * 닫는다(값의 근거는 `TranscriptionProperties.WatchdogProperties`). 그동안 다른 참가자의 새 녹음은
 * 막힌다(`RecorderDisconnectedException`).
 *
 * 닫은 ACTIVE 세션은 항상 `TRUNCATED` 다 — `stop` 을 못 받았다는 뜻이기 때문이다.
 *
 * READY 는 만든 뒤 부착이 실패(마이크 거부·탭 닫힘)하면 아무도 닫지 않는다. 그동안 회의는 진행 중으로 남아 다른 기기에는
 * 녹음 중으로 보이고, 일시정지 리마인더·자동 종료(일시정지만 본다)에서도 빠진다. 만료(`readyExpiresAt`)가 지나면
 * `READY_TIMEOUT` 으로 닫아 회의를 일시정지로 돌린다. 새 시작이 만료된 READY 를 걷는 것과 같은 판정·사유다.
 */
@Service
class CloseStaleTranscriptionSessionsService(
    private val sessionRepository: TranscriptionSessionRepository,
    private val noteRepository: NoteRepository,
    private val properties: TranscriptionProperties,
    private val clock: Clock,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val audioIngestHandler: AudioIngestHandler,
    private val transactionTemplate: TransactionTemplate,
    private val metrics: TranscriptionMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 지난 판이 DB 때문에 실패했나. DB 가 멎은 동안은 어느 부착도 리스를 못 밀어 살아 있는 녹음도 식어 보인다.
     * DB 가 돌아온 것을 본 판은 닫지 않고 건너뛰어 부착들이 다음 판까지(1분) 리스를 다시 밀게 한다. 아직 죽어 있는
     * 판에 표시를 지우면 그다음 판이 복구 직후라도 닫는다.
     */
    @Volatile
    private var dbFailedLastRun = false

    operator fun invoke() {
        try {
            if (dbFailedLastRun) {
                val now = clock.instant()
                sessionRepository.findStale(now.minus(properties.watchdog.abandonAfter), now)
                dbFailedLastRun = false
                log.info("전사 세션 워치독 건너뜀: reason=db_recovered")
                return
            }
            sweep()
        } catch (exception: DataAccessException) {
            dbFailedLastRun = true
            throw exception
        } catch (exception: TransactionException) {
            dbFailedLastRun = true
            throw exception
        }
    }

    private fun sweep() {
        val now = clock.instant()
        val window = properties.watchdog.abandonAfter
        // 봉인은 행에서 길이를 센다. 녹음하던 서버가 ACK 뒤 행을 남기기 전에 죽었으면 그 소리는 S3 에만 있다.
        // S3 호출이라 잠그는 트랜잭션 밖에서 먼저 한다
        sessionRepository.findStale(now.minus(window), now)
            .forEach { audioIngestHandler.reconcileSession(it.sessionId) }
        transactionTemplate.executeWithoutResult { closeAbandoned(now, window) }
    }

    private fun closeAbandoned(now: Instant, window: Duration) {
        // 회의 id 순으로 돈다. 한 트랜잭션에서 회의를 여럿 잠그는 자리라, 순서가 없으면
        // 같은 회의 둘을 다른 순서로 잡는 다른 경로(연동)와 서로 물린다. 조회가 순서를
        // 보장하지 않으므로 여기서 정렬한다 — 전역 순서는 한 곳만 지켜서는 성립하지 않는다.
        val stale = sessionRepository.findStale(now.minus(window), now).sortedBy { it.noteId }
        stale.forEach { ref ->
            val sessionId = ref.sessionId
            val (note, session) = sessionRepository.lockNoteThenSession(noteRepository, sessionId, ref.noteId)
                ?: return@forEach
            if (note.meetingStatus == MeetingStatus.ENDED) return@forEach
            // 판정을 잠금 아래에서 다시 한다. 목록은 잠그기 전에 떴다 — 그 사이 브라우저가 다시 붙으면
            // 리스가 갱신되는데, 상태만 다시 보면 여전히 `ACTIVE` 라 정상 녹음을 끊는다.
            val reason = session.staleReason(now, window) ?: return@forEach
            if (reason == TranscriptionSessionEndReason.READY_TIMEOUT) {
                interruptHandler.expireReady(note, session, now)
                log.info("만료된 전사 세션 종료 완료: sessionId={}, noteId={}", sessionId, session.noteId)
                return@forEach
            }

            val leaseAgeMs = session.leaseAgeMs(now) ?: session.startedAt?.let { Duration.between(it, now).toMillis() }
            val closed = interruptHandler.interrupt(note, session, reason, now)
            // 창이 끝나도록 못 붙은 세션은 재연결 SLI 의 missed 다 (APP-877). 실제로 닫은 한 번만 센다
            if (closed) metrics.reattachAbandoned(metrics.trafficOf(note.projectId))
            log.warn(
                "버려진 전사 세션 종료 완료: sessionId={}, noteId={}, leaseAgeMs={}, abandonAfterMs={}, seal={}",
                sessionId,
                session.noteId,
                leaseAgeMs,
                window.toMillis(),
                note.recordingSeal,
            )
        }
    }
}
