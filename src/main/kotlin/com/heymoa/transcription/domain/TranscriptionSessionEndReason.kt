package com.heymoa.transcription.domain

enum class TranscriptionSessionEndReason {
    READY_TIMEOUT,
    CLIENT_DISCONNECTED,
    CLIENT_PROTOCOL_ERROR,
    STT_PROVIDER_ERROR,
    INTERNAL_ERROR,
    MEETING_ENDED,

    /**
     * 부착의 리스가 끝난 뒤 `abandonAfter` 동안 아무도 다시 안 붙어 워치독(또는 남의 시작)이 닫았다. 같은 탭이
     * 새로 시작해 옛 세션을 닫은 것도 이것이다 — 그 탭이 떠났다는 뜻이라 사정이 같다.
     * **원인은 주장하지 않는다** — 브라우저가 떠났는지, 서버가 죽었는지, 그 사이가 갈렸는지 모른다.
     *
     * `CLIENT_DISCONNECTED` 는 **새로 생산되지 않는다.** 연결이 끊겨도 세션을 끝내지 않게 되었다.
     * 그 값을 가진 옛 행이 있어 지우지 않는다.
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
