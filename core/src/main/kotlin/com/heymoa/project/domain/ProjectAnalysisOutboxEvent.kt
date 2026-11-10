package com.heymoa.project.domain

/** project 가 아웃박스로 내보내는 이벤트. */
enum class ProjectAnalysisOutboxEvent {
    /**
     * 회의 최종 검토가 승인됐다(APP-1459). ai 가 받으면 그 프로젝트의 지식 변경분과 회의록 전용 변경분을 승인 판으로
     * 따라잡는다. 페이로드는 `projectId`·`workspaceId`·`noteId`·`approvalVersion`·`approvedBy`·`approvedAt` 이고
     * `approvedBy` 가 ai 가 변경분을 부를 때의 `requestedBy` 다.
     */
    MEETING_REVIEW_APPROVED,
}
