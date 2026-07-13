package com.heymoa.transcription.application.dto

import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import java.time.Instant

data class TranscriptionSessionResult(
    val sessionId: String,
    val noteId: String,
    val status: TranscriptionSessionStatus,
    val readyExpiresAt: Instant,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val endReason: TranscriptionSessionEndReason?,
) {
    companion object {
        fun from(session: TranscriptionSession): TranscriptionSessionResult = TranscriptionSessionResult(
            requireNotNull(session.id) { "저장된 전사 세션 ID가 없습니다." },
            session.noteId,
            session.status,
            session.readyExpiresAt,
            session.startedAt,
            session.endedAt,
            session.endReason,
        )
    }
}
