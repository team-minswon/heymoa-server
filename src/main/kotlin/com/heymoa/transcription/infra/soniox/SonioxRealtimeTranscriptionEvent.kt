package com.heymoa.transcription.infra.soniox

import com.heymoa.transcription.domain.TranscriptToken

/**
 * Soniox 실시간 STT 가 보내는 것 (APP-417).
 *
 * ElevenLabs 와 가장 다른 점은 **텍스트가 아니라 토큰이 온다**는 것이다. 토큰마다 시각이
 * 붙어 있어서, 받은 바이트 수로 시각을 계산하던 것이 통째로 사라진다.
 */
sealed interface SonioxRealtimeTranscriptionEvent {
    data class Tokens(val tokens: List<TranscriptToken>) : SonioxRealtimeTranscriptionEvent

    /** `finalize` 에 대한 응답이 끝났다. 이 신호로 drain 을 닫는다. */
    data object Finished : SonioxRealtimeTranscriptionEvent

    /**
     * 업체가 보낸 오류.
     *
     * **[type] 으로 분기한다.** 업체가 「릴리스 간 안정적인 값은 `error_type` 이고
     * `error_message` 로 분기하지 말라」고 못 박았다. [code] 는 숫자라 사람이 읽을 때만 쓴다.
     *
     * https://soniox.com/docs/stt/rt/error-handling
     */
    data class Error(
        val code: String,
        val message: String,
        /** 업체가 안 주면 빈 값. 우리가 만든 오류(transport 죽음)도 빈 값이다. */
        val type: String = "",
    ) : SonioxRealtimeTranscriptionEvent {
        /**
         * **다시 열면 답이 달라지는 오류인가.**
         *
         * 「업체가 보냈나」로 가르면 안 된다 — 인증 실패도 유휴 타임아웃도 다 업체가 보낸다.
         * 가르는 기준은 **재시도가 뜻이 있나**이고, 업체 문서가 셋을 그렇게 지목했다.
         *
         * 모르는 값은 치명으로 둔다. 되살릴 수 있는 것을 못 되살리는 쪽이, 되살릴 수 없는
         * 것을 무한히 되살리는 쪽보다 낫다 — 로그에 남으니 다음에 이 목록을 넓히면 된다.
         */
        val retryable: Boolean get() = type in RETRYABLE_TYPES

        companion object {
            /**
             * 유휴 타임아웃 · 스트림 상한 도달 · 일시 장애 · 업체 내부 오류. 문서가 재시도를 지시하거나 허용한다.
             *
             * **`limit_exceeded`(429) 는 넣지 않는다.** 동시 스트림·분당 요청 한도라 곧바로 다시 열면
             * 요청만 늘고 자리는 안 난다. 재연결에 대기가 없으므로 세 번 연달아 두드리고 죽는다.
             */
            val RETRYABLE_TYPES =
                setOf("request_timeout", "max_duration_reached", "service_unavailable", "internal_error")
        }
    }

    data class Closed(val statusCode: Int, val reason: String) : SonioxRealtimeTranscriptionEvent
}
