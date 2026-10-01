package com.heymoa.project.domain

/** project 가 아웃박스로 내보내는 이벤트. */
enum class ProjectAnalysisOutboxEvent {
    /** ai 가 큐에서 요청 ID 를 받아 본문을 `GET /internal/v1/project-analyses/{requestId}` 로 되받는다. */
    PROJECT_ANALYSIS_REQUESTED,
}
