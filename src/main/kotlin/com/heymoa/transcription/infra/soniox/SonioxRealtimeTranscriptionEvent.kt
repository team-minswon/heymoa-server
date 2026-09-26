package com.heymoa.transcription.infra.soniox

/**
 * Soniox 실시간 STT 가 보내는 것 (APP-417).
 *
 * ElevenLabs 와 가장 다른 점은 **텍스트가 아니라 토큰이 온다**는 것이다. 토큰마다 시각이
 * 붙어 있어서, 받은 바이트 수로 시각을 계산하던 것이 통째로 사라진다.
 */
sealed interface SonioxRealtimeTranscriptionEvent {
    data class Tokens(val tokens: List<Token>) : SonioxRealtimeTranscriptionEvent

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

    /**
     * 토큰 하나.
     *
     * [isFinal] 과 [text] 가 `<end>` 인지는 **다른 질문**이다.
     *
     * ```
     * isFinal   이 토큰은 안 바뀐다      — 내구성
     * <end>     여기가 발화 끝이다        — 묶는 단위
     * ```
     *
     * 같은 것으로 보면 저장 구조가 틀어진다. 비확정 토큰은 다음 응답에서 통째로 바뀐다.
     */
    data class Token(
        val text: String,
        /** 스트림이 열린 뒤로 흐른 시간. **회의 축이 아니다** — 스트림마다 0부터다. */
        val startMs: Long,
        val endMs: Long,
        val isFinal: Boolean,
        val confidence: Double?,
        val language: String?,
    ) {
        /**
         * 발화가 여기서 끝났다. 텍스트에 안 넣는다.
         *
         * https://soniox.com/docs/stt/rt/endpoint-detection
         */
        val isEndMarker: Boolean get() = text == END_MARKER

        /** `finalize` 가 확정한 자리. 여기까지가 drain 이다. */
        val isFinalizeMarker: Boolean get() = text == FINALIZE_MARKER

        val isMarker: Boolean get() = isEndMarker || isFinalizeMarker

        companion object {
            const val END_MARKER = "<end>"
            const val FINALIZE_MARKER = "<fin>"
        }
    }
}
