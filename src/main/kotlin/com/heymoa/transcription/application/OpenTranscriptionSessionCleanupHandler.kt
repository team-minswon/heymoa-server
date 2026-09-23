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
 * **전에는 ACTIVE 세션을 409 로 거절했다.** 그것이 web 에게 「STOMP `stop` → `completed` 대기 →
 * REST 종료」 순서를 강제했고, 그 순서가 어디선가 어긋나면 회의가 워치독이 돌 때까지 물렸다.
 * 거절 대신 닫는다.
 *
 * **닫기만 하면 안 된다.** ACTIVE 세션은 봉인·오디오 표시·정지 이벤트를 함께 남긴다.
 * `stop` 을 못 받았으니 [RecordingSeal.TRUNCATED] 다.
 */
@Component
class OpenTranscriptionSessionCleanupHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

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
