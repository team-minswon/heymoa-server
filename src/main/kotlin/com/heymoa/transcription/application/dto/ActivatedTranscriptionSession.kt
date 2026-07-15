package com.heymoa.transcription.application.dto

import com.heymoa.transcription.domain.TranscriptionSession

data class ActivatedTranscriptionSession(val sessionId: String) {
    companion object {
        fun from(session: TranscriptionSession): ActivatedTranscriptionSession =
            ActivatedTranscriptionSession(requireNotNull(session.id) { "저장된 전사 세션 ID가 없습니다." })
    }
}
