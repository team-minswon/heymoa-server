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

    data class Error(val code: String, val message: String) : SonioxRealtimeTranscriptionEvent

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
