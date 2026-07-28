package com.heymoa.transcription.presentation.api.dto

import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import java.time.Instant

data class CurrentTranscriptionSessionResponse(
    val sessionId: String,
    val noteId: String,
    val status: TranscriptionSessionStatus,
    val readyExpiresAt: Instant,
    val startedAt: Instant?,
) {
    companion object {
        fun from(result: TranscriptionSessionResult): CurrentTranscriptionSessionResponse =
            CurrentTranscriptionSessionResponse(
                result.sessionId,
                result.noteId,
                result.status,
                result.readyExpiresAt,
                result.startedAt,
            )
    }
}
