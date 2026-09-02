package com.heymoa.transcription.domain

enum class TranscriptionSessionEndReason {
    READY_TIMEOUT,
    CLIENT_DISCONNECTED,
    CLIENT_PROTOCOL_ERROR,
    STT_PROVIDER_ERROR,
    INTERNAL_ERROR,
    MEETING_ENDED,

    /**
     * 조각이 `staleAfter` 동안 안 와서 워치독이 닫았다. **원인은 주장하지 않는다** — 브라우저가
     * 끊겼는지, 서버가 죽었는지, 그 사이가 갈렸는지 워치독은 구분할 수 없다.
     * `CLIENT_DISCONNECTED` 는 `SessionDisconnectEvent` 를 **실제로 받은** 자리에만 쓴다.
     */
    HEARTBEAT_TIMEOUT,

    /**
     * **legacy — 새로 생산되지 않는다.** APP-218에서 회의 중지(`MeetingStatus.PAUSED`)를 폐기하며
     * 이 사유를 만들던 경로가 사라졌다. 값 자체는 남긴다 — 과거에 회의 중지로 끊긴 세션 행들이
     * 실제로 이 값을 갖고 있고, `@Enumerated(EnumType.STRING)`이라 지우면 그 행을 읽지 못한다.
     * 다른 사유로 덮어쓰면 이력이 거짓이 되므로 덮어쓰지도 않는다.
     */
    MEETING_PAUSED,
}
