package com.heymoa.transcription.application

import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 회의 종료 전 열린 전사 세션을 정리한다 (APP-218에서 PauseMeeting이 사라져 호출자는 EndMeeting 하나).
 * ACTIVE 세션이 있으면 web이 녹음 스트림을 먼저 끊어야 하므로 409로 거부하고,
 * 남은 READY 세션은 주어진 사유로 중단한다. 호출자의 트랜잭션에 참여한다.
 */
@Component
class OpenTranscriptionSessionCleanupHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
) {
    fun interruptOpenSession(noteId: String, endReason: TranscriptionSessionEndReason) {
        sessionRepository.findOpenByNoteIdForUpdate(noteId)?.let { open ->
            if (open.status == TranscriptionSessionStatus.ACTIVE) {
                throw ActiveTranscriptionSessionException()
            }
            open.interrupt(endReason, clock.instant())
        }
    }
}
