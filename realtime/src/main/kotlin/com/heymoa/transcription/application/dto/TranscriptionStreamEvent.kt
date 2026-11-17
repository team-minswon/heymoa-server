package com.heymoa.transcription.application.dto

sealed interface TranscriptionStreamEvent {
    /** 아무것도 없으면 `-1` 입니다. */
    data class Connected(val sessionId: String, val epoch: Int, val durableThroughSeq: Int) : TranscriptionStreamEvent

    /** [overlap] 이면 이 소켓을 닫지 말고 서버가 닫을 때까지 새 소켓과 둘 다에 보냅니다. */
    data class Reattach(val delayMs: Int, val reason: String, val overlap: Boolean = false) : TranscriptionStreamEvent

    data class Superseded(val sessionId: String) : TranscriptionStreamEvent

    data class Partial(val utteranceId: String, val confirmedText: String, val pendingText: String) :
        TranscriptionStreamEvent

    data class Final(
        val segmentId: String,
        val utteranceId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val speakerLabel: String?,
    ) : TranscriptionStreamEvent

    /** 누적값입니다. 소리의 내구성만 증명하고 그 구간의 전사가 저장됐다는 뜻은 아닙니다. */
    data class Ack(val throughChunkSeq: Int) : TranscriptionStreamEvent

    data class CaptureState(val state: State) : TranscriptionStreamEvent {
        enum class State { LIVE, DEGRADED }
    }

    data class Completed(val sessionId: String) : TranscriptionStreamEvent

    data class Error(val code: Code, val message: String, val reason: Reason? = null) : TranscriptionStreamEvent

    enum class Reason {
        MEETING_ENDED,

        SESSION_CLOSED,
    }

    enum class Code {
        INVALID_CLIENT_MESSAGE,
        INVALID_AUDIO_FRAME,
        STT_CONNECTION_FAILED,
        STT_TRANSCRIPTION_FAILED,
        INTERNAL_ERROR,

        NOT_SESSION_OWNER,

        SESSION_NOT_CONNECTABLE,
    }
}
