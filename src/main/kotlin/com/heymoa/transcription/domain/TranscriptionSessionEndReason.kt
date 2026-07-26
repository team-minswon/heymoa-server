package com.heymoa.transcription.domain

enum class TranscriptionSessionEndReason {
    READY_TIMEOUT,
    CLIENT_DISCONNECTED,
    CLIENT_PROTOCOL_ERROR,
    STT_PROVIDER_ERROR,
    INTERNAL_ERROR,
    MEETING_ENDED,

    /**
     * **legacy — 새로 생산되지 않는다.** APP-218에서 회의 중지(`MeetingStatus.PAUSED`)를 폐기하며
     * 이 사유를 만들던 경로가 사라졌다. 값 자체는 남긴다 — 과거에 회의 중지로 끊긴 세션 행들이
     * 실제로 이 값을 갖고 있고, `@Enumerated(EnumType.STRING)`이라 지우면 그 행을 읽지 못한다.
     * 다른 사유로 덮어쓰면 이력이 거짓이 되므로 덮어쓰지도 않는다.
     */
    MEETING_PAUSED,
}
