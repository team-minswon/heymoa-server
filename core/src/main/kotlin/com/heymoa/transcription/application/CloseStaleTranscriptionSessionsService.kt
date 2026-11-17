package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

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

    @Volatile
    private var dbFailedLastRun = false

    private val failedSessionIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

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
        val stale = sessionRepository.findStale(now.minus(window), now)
        stale.forEach { audioIngestHandler.reconcileSession(it.sessionId) }
        stale.forEach { withLogContext(LogContext.NOTE_ID to it.noteId) { closeIsolated(it, now, window) } }
        failedSessionIds.retainAll(stale.mapTo(HashSet()) { it.sessionId })
    }

    private fun closeIsolated(ref: TranscriptionSessionRef, now: Instant, window: Duration) {
        try {
            transactionTemplate.executeWithoutResult { closeAbandoned(ref, now, window) }
        } catch (exception: Exception) {
            if (exception.isDatabaseOutage()) throw exception
            if (failedSessionIds.add(ref.sessionId)) {
                log.error("버려진 전사 세션 종료 실패: sessionId={}, noteId={}", ref.sessionId, ref.noteId, exception)
            } else {
                log.warn(
                    "버려진 전사 세션 종료 실패: sessionId={}, noteId={}, exception={}",
                    ref.sessionId,
                    ref.noteId,
                    exception.javaClass.simpleName,
                )
            }
        }
    }

    private fun Exception.isDatabaseOutage(): Boolean =
        this is TransactionException || (this is DataAccessException && this !is DataIntegrityViolationException)

    private fun closeAbandoned(ref: TranscriptionSessionRef, now: Instant, window: Duration) {
        val sessionId = ref.sessionId
        val (note, session) = sessionRepository.lockNoteThenSession(noteRepository, sessionId, ref.noteId) ?: return
        if (note.meetingStatus == MeetingStatus.ENDED) return
        val reason = session.staleReason(now, window) ?: return
        if (reason == TranscriptionSessionEndReason.READY_TIMEOUT) {
            interruptHandler.expireReady(note, session, now)
            log.info("만료된 전사 세션 종료 완료: sessionId={}, noteId={}", sessionId, session.noteId)
            return
        }

        val leaseAgeMs = session.leaseAgeMs(now) ?: session.startedAt?.let { Duration.between(it, now).toMillis() }
        val closed = interruptHandler.interrupt(note, session, reason, now)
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
