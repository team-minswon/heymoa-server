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

/**
 * 회의 종료 전 열린 전사 세션을 닫는다. 호출자는 `EndMeeting` 하나이고 그 트랜잭션에 참여한다.
 * 예외는 [reconcileStreamlessSession] 으로, 새 시작도 트랜잭션 밖에서 부른다.
 *
 * 녹음 중([isRecording])이면 종료가 먼저 거절하므로, 여기 닿는 것은 만료된 READY 와 리스가 식은 ACTIVE 다.
 * ACTIVE 면 봉인·오디오 표시·정지 이벤트를 함께 남긴다 — `stop` 을 못 받았으니 [RecordingSeal.TRUNCATED] 다.
 */
@Component
class OpenTranscriptionSessionCleanupHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val clock: Clock,
    private val audioIngestHandler: AudioIngestHandler,
    private val properties: TranscriptionProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 열린 세션이 녹음 중이거나 곧 녹음을 시작하는가. 호출자가 노트를 먼저 잠근다. 판정은
     * [com.heymoa.transcription.domain.TranscriptionSession.isRecording] 이 한다.
     *
     * 만료된 READY 는 아니다. 시작만 누르고 소켓을 못 붙인 회의가 그 세션을 둔 채
     * IN_PROGRESS 로 남는다 — 워치독은 ACTIVE 만 걷으므로, 이것까지 녹음 중으로 치면 그 회의는
     * 아무도 끝내지 못한다. 리스가 식은 ACTIVE 도 아니다 — 끊긴 녹음은 워치독까지 남는다.
     */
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

    /**
     * 회의 종료([caller] `end`)나 새 시작(`start`)이 닫을 리스가 식은 ACTIVE 의 S3 를 행과 맞춘다.
     * 봉인은 행에서 길이를 세는데, 녹음하던 서버가 ACK 뒤 행을 남기기 전에 죽었으면 그 소리는 S3 에만 있다 —
     * 행만 세면 0 으로 굳고, 이미 봉인된 세션이라 정산도 다시 안 본다.
     *
     * S3 호출이라 잠그는 트랜잭션 밖에서 먼저 부른다. 사용자 요청이라 부착과 같은 상한까지만 기다린다. 넘으면
     * 행만으로 봉인되고 대조는 뒤에서 마친다 — 그 경우 늦게 되살아난 행은 이 봉인에 안 들어간다.
     */
    fun reconcileStreamlessSession(noteId: String, caller: String) {
        val open = sessionRepository.findOpenByNoteId(noteId) ?: return
        val sessionId = requireNotNull(open.id)
        if (open.status != TranscriptionSessionStatus.ACTIVE || open.leaseHeld(clock.instant()) ||
            open.audioSamples != null
        ) {
            return
        }
        val startedAt = System.nanoTime()
        // 가상 스레드는 요청 스레드의 MDC 를 물려받지 않는다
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
