package com.heymoa.project.domain

/** 회의 확정 근거 대조 실패(409)의 사유. 오류 응답에는 싣지 않고 로그에 남긴다. */
enum class MeetingApprovalConflictReason {
    REVIEW_ID_MISMATCH,
    ANALYSIS_NOT_READY,
    NODE_NOT_CURRENT,
    CONCURRENT_APPROVAL,
}
