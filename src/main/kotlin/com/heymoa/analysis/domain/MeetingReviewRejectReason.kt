package com.heymoa.analysis.domain

/** 검토 항목 거절(400)의 사유. 오류 응답에는 싣지 않고 로그에 남긴다. */
enum class MeetingReviewRejectReason {
    CONTENT_BLANK,
    ASSIGNEE_BLANK,
    DUE_BLANK,
    CITATION_DUPLICATED,
    CITATION_SEGMENT_UNKNOWN,
}
