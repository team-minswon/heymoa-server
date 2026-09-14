package com.heymoa.analysis.domain

/** 검토 항목 저장을 application 이 거절(400)한 사유. 형식은 DTO validator 가 먼저 본다. */
enum class MeetingReviewRejectReason {
    CITATION_SEGMENT_UNKNOWN,
    ASSIGNEE_UNKNOWN,
    ASSIGNEE_NOT_ALLOWED,
    DECISION_TARGET_UNKNOWN,
    DECISION_NOT_ALLOWED,
}
