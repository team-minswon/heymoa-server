package com.heymoa.analysis.domain

/** analysis 가 아웃박스로 내보내는 이벤트. */
enum class MeetingAnalysisOutboxEvent {
    /** ai 가 큐에서 요청 ID 를 받아 본문을 `GET /internal/v1/meeting-analyses/{requestId}` 로 되받는다. */
    MEETING_ANALYSIS_REQUESTED,
}
