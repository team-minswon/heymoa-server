package com.heymoa.transcription.application.dto

sealed interface TranscriptionStreamEvent {
    data class Connected(val sessionId: String) : TranscriptionStreamEvent

    /** 본문이 두 토막인 근거는 `UtteranceAccumulator.AcceptResult` 에 있다. */
    data class Partial(val utteranceId: String, val confirmedText: String, val pendingText: String) :
        TranscriptionStreamEvent

    data class Final(
        val segmentId: String,
        val utteranceId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
        /** PRO-32 가 회의 뒤에 채운다. 실시간에는 항상 `null` 이다. */
        val speakerLabel: String?,
    ) : TranscriptionStreamEvent

    /**
     * [throughChunkSeq] 까지 **내구 쓰기가 끝났다** (APP-416). 누적값이라 조각마다 안 보내도 된다.
     *
     * 소리의 내구성만 증명한다 — 그 구간의 전사가 저장됐다는 뜻이 아니다.
     */
    data class Ack(val throughChunkSeq: Int) : TranscriptionStreamEvent

    /**
     * 살아 있는 동안만 존재한다. 회복하면 사라지고 **조회 응답에 안 남는다**.
     *
     * `LOST`(조각이 안 온다)를 뺐다 — 조각을 안 보내는 당사자가 그 브라우저라 이미 알고 있고,
     * 정말 네트워크가 끊긴 경우엔 이 말이 닿지도 않는다. 끊긴 사실은 조회의 공백이 더 정확히
     * 말한다. 남은 하나는 **서버만 아는 것**이다 — 업체가 죽어 소리는 쌓이는데 글자만 멈췄다.
     */
    data class CaptureState(val state: State) : TranscriptionStreamEvent {
        enum class State { LIVE, DEGRADED }
    }

    data class Completed(val sessionId: String) : TranscriptionStreamEvent

    data class Error(val code: Code, val message: String) : TranscriptionStreamEvent

    enum class Code {
        INVALID_CLIENT_MESSAGE,
        INVALID_AUDIO_FRAME,
        STT_CONNECTION_FAILED,
        STT_TRANSCRIPTION_FAILED,
        INTERNAL_ERROR,

        /**
         * 이 스트림의 주인이 아니다.
         *
         * 전에는 이 거절이 `STT_CONNECTION_FAILED` 로 나갔다. **다시 시도할 수 있는 실패와
         * 원리적으로 안 되는 거절을 화면이 못 갈랐다** — 업체가 죽은 줄 알고 재연결을 돈다.
         */
        NOT_SESSION_OWNER,

        /**
         * 이 세션은 더 이상 연결할 수 있는 상태가 아니다 — 이미 닫혔거나, 회의가 끝났거나,
         * 다른 탭이 먼저 붙었다. 재시도해도 같다.
         */
        SESSION_NOT_CONNECTABLE,
    }
}
