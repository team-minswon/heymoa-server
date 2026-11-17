package com.heymoa.transcription.application

import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.shared.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class OpenTranscriptionSessionCleanupHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val clock: Clock,
    private val audioIngestHandler: AudioIngestHandler,
    private val properties: TranscriptionProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun isRecording(noteId: String): Boolean {
        val open = sessionRepository.findOpenByNoteIdForUpdate(noteId)
        val now = clock.instant()
        val recording = open?.isRecording(now) ?: false
        log.info(
            "회의 종료 판정: noteId={}, recording={}, sessionId={}, sessionStatus={}, leaseHeld={}, leaseAgeMs={}",
            noteId,
            recording,
            open?.id,
            open?.status,
            open?.leaseHeld(now),
            open?.leaseAgeMs(now),
        )
        return recording
    }

    fun reconcileStreamlessSession(noteId: String, caller: String) {
        val open = sessionRepository.findOpenByNoteId(noteId) ?: return
        val sessionId = requireNotNull(open.id)
        if (open.status != TranscriptionSessionStatus.ACTIVE || open.leaseHeld(clock.instant()) ||
            open.audioSamples != null
        ) {
            return
        }
        val startedAt = System.nanoTime()
        // 가상 스레드는 요청 스레드의 MDC 를 물려받지 않습니다
        val reconcile = Thread.ofVirtual().name("transcription-reconcile-$sessionId").start {
            withLogContext(LogContext.NOTE_ID to noteId) { audioIngestHandler.reconcileSession(sessionId) }
        }
        if (reconcile.join(properties.audio.reconcileBeforeAttach)) return
        log.warn(
            "봉인 전 오디오 대조 실패: caller={}, noteId={}, sessionId={}, reason=timeout, elapsedMs={}",
            caller,
            noteId,
            sessionId,
            millisSince(startedAt),
        )
    }

    fun interruptOpenSession(note: Note, endReason: TranscriptionSessionEndReason) {
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        val open = sessionRepository.findOpenByNoteIdForUpdate(noteId) ?: return
        val closedAt = clock.instant()
        val wasActive = interruptHandler.interrupt(note, open, endReason, closedAt)
        log.info(
            "전사 세션 종료 완료: noteId={}, sessionId={}, wasActive={}, endReason={}",
            noteId,
            open.id,
            wasActive,
            endReason,
        )
    }
}
