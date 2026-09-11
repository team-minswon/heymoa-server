package com.heymoa.analysis.domain

/** 회의 분석 요청·결과가 보관 사실과 어긋난(409) 사유. 오류 응답에는 싣지 않고 로그에 남긴다. */
enum class MeetingAnalysisConflictReason {
    REQUEST_ID,
    NOTE,
    PROJECT,
    REQUESTED_REGIONS,
    PREVIOUS_RUN,
    RETAINED_RESULTS,

    STORED_REQUEST_MISMATCH,
    EXECUTION_REBOUND,
    CALLBACK_BODY_DIFFERENT,
    FLOW_NOT_RETRYABLE,
}
