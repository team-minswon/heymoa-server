package com.heymoa.transcription.infra.soniox

import com.heymoa.transcription.domain.TranscriptToken

sealed interface SonioxRealtimeTranscriptionEvent {
    data class Tokens(val tokens: List<TranscriptToken>) : SonioxRealtimeTranscriptionEvent

    data object Finished : SonioxRealtimeTranscriptionEvent

    /** 업체가 릴리스 간 안정적인 값은 `error_type` 이고 `error_message` 로 분기하지 말라고 했습니다. https://soniox.com/docs/stt/rt/error-handling */
    data class Error(val code: String, val message: String, val type: String = "") : SonioxRealtimeTranscriptionEvent {
        val retryable: Boolean get() = type in RETRYABLE_TYPES

        companion object {
            /** 업체 문서가 재시도를 지시·허용한 값입니다. `limit_exceeded`(429)는 동시 스트림·분당 한도라 곧바로 다시 열면 요청만 늘어 넣지 않습니다. */
            val RETRYABLE_TYPES =
                setOf("request_timeout", "max_duration_reached", "service_unavailable", "internal_error")
        }
    }

    data class Closed(val statusCode: Int, val reason: String) : SonioxRealtimeTranscriptionEvent
}
