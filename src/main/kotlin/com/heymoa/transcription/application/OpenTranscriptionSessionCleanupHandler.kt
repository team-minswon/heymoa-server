package com.heymoa.transcription.application

import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 회의 종료 전 열린 전사 세션을 닫는다. 호출자는 `EndMeeting` 하나이고 그 트랜잭션에 참여한다.
 *
 * 녹음 중([isRecording])이면 종료가 먼저 거절하므로, 여기 닿는 것은 만료된 READY 다.
 * 그래도 ACTIVE 가 오면 봉인·오디오 표시·정지 이벤트를 함께 남긴다 — `stop` 을 못 받았으니
 * [RecordingSeal.TRUNCATED] 다.
 */
@Component
class OpenTranscriptionSessionCleanupHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 열린 세션이 녹음 중이거나 곧 녹음을 시작하는가. 호출자가 노트를 먼저 잠근다.
     *
     * **만료된 READY 는 아니다.** 시작만 누르고 소켓을 못 붙인 회의가 그 세션을 둔 채
     * IN_PROGRESS 로 남는다 — 워치독은 ACTIVE 만 걷으므로, 이것까지 녹음 중으로 치면 그 회의는
     * 아무도 끝내지 못한다.
     */
    fun isRecording(noteId: String): Boolean {
        val open = sessionRepository.findOpenByNoteIdForUpdate(noteId) ?: return false
        return !open.isReadyExpired(clock.instant())
    }

    fun interruptOpenSession(note: Note, endReason: TranscriptionSessionEndReason) {
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        val open = sessionRepository.findOpenByNoteIdForUpdate(noteId) ?: return
        val closedAt = clock.instant()
        val wasActive = interruptHandler.interrupt(note, open, endReason, closedAt)
        log.info(
            "회의 종료로 전사 세션을 닫습니다: noteId={}, sessionId={}, wasActive={}, endReason={}",
            noteId,
            open.id,
            wasActive,
            endReason,
        )
    }
}
