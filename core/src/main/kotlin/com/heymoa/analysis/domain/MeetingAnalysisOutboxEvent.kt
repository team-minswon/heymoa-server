package com.heymoa.analysis.domain

enum class MeetingAnalysisOutboxEvent {
    /** ai 가 큐에서 요청 ID 를 받아 본문을 `GET /internal/v1/meeting-analyses/{requestId}` 로 되받습니다. */
    MEETING_ANALYSIS_REQUESTED,
}
