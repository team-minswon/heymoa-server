package com.heymoa.transcription.application.dto

import com.heymoa.transcription.domain.TranscriptionSession

/**
 * [noteOffsetMs] 가 여기 실리는 이유는 **스트림 원점이 그 위에 서기 때문**이다 (APP-417).
 * 토큰의 `start_ms` 는 스트림마다 0부터라, 세션이 회의 축 어디서 시작했는지를 알아야 한다.
 */
data class ActivatedTranscriptionSession(val sessionId: String, val noteOffsetMs: Long) {
    companion object {
        fun from(session: TranscriptionSession): ActivatedTranscriptionSession = ActivatedTranscriptionSession(
            requireNotNull(session.id) { "저장된 전사 세션 ID가 없습니다." },
            session.noteOffsetMs ?: 0,
        )
    }
}
