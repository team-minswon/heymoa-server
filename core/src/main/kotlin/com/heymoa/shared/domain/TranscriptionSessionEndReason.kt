package com.heymoa.shared.domain

enum class TranscriptionSessionEndReason {
    READY_TIMEOUT,
    CLIENT_DISCONNECTED,
    CLIENT_PROTOCOL_ERROR,
    STT_PROVIDER_ERROR,
    INTERNAL_ERROR,
    MEETING_ENDED,

    HEARTBEAT_TIMEOUT,

    /** 새로 생산되지 않는 값입니다. `@Enumerated(EnumType.STRING)` 이라 지우면 이 값을 가진 옛 행을 읽지 못합니다. */
    MEETING_PAUSED,
}
