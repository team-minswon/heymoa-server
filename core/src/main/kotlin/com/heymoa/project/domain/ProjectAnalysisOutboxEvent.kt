package com.heymoa.project.domain

enum class ProjectAnalysisOutboxEvent {
    /**
     * 회의 최종 검토 승인입니다. 페이로드는 `projectId`·`workspaceId`·`noteId`·`approvalVersion`·`approvedBy`·`approvedAt` 이고
     * `approvedBy` 가 ai 가 변경분을 부를 때의 `requestedBy` 입니다.
     */
    MEETING_REVIEW_APPROVED,
}
