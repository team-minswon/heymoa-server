package com.heymoa.transcription.presentation.api.dto

import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import java.time.Instant

data class TranscriptionSessionResponse(
    val sessionId: String,
    val noteId: String,
    val status: TranscriptionSessionStatus,
    val readyExpiresAt: Instant,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val endReason: TranscriptionSessionEndReason?,
) {
    companion object {
        fun from(result: TranscriptionSessionResult): TranscriptionSessionResponse = TranscriptionSessionResponse(
            result.sessionId,
            result.noteId,
            result.status,
            result.readyExpiresAt,
            result.startedAt,
            result.endedAt,
            result.endReason,
        )
    }
}
