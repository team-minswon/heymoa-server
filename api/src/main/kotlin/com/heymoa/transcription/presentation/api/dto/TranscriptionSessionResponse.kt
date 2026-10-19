package com.heymoa.transcription.presentation.api.dto

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import java.time.Instant

data class TranscriptionSessionResponse(
    val sessionId: String,
    val noteId: String,
    val status: TranscriptionSessionStatus,
    val readyExpiresAt: Instant,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val endReason: TranscriptionSessionEndReason?,
    /** 이 호출이 사용자의 첫 녹음 세션을 만들었을 때만 true — 세션 생성 응답에서만 true 가 될 수 있다. */
    val firstRecording: Boolean = false,
) {
    companion object {
        fun from(result: TranscriptionSessionResult, firstRecording: Boolean = false): TranscriptionSessionResponse =
            TranscriptionSessionResponse(
                result.sessionId,
                result.noteId,
                result.status,
                result.readyExpiresAt,
                result.startedAt,
                result.endedAt,
                result.endReason,
                firstRecording,
            )
    }
}
