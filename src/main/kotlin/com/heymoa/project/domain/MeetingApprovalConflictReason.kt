package com.heymoa.project.domain

/** 회의 승인 근거 대조 실패(409)의 사유. 오류 응답에는 싣지 않고 로그에 남긴다. */
enum class MeetingApprovalConflictReason {
    PROJECT_VERSION_CHANGED,
    NOTE_PROJECT_MISMATCH,
    REVIEW_ID_MISMATCH,
    COMPARISON_REQUEST_UNKNOWN,
    COMPARISON_REQUEST_MISMATCH,
    COMPARISON_RESULT_MISSING,
    COMPARISON_RESULT_MISMATCH,
    SOURCE_CHANGED,
    CONCURRENT_APPROVAL,
}
