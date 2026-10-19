package com.heymoa.analysis.domain

/** 회의 분석 요청·결과가 보관 사실과 어긋난(409) 사유. 오류 응답에는 싣지 않고 로그에 남긴다. */
enum class MeetingAnalysisConflictReason {
    REQUEST_ID,
    NOTE,
    PROJECT,
    REQUESTED_REGIONS,
    SCHEMA_VERSION,

    EXECUTION_REBOUND,
    CALLBACK_BODY_DIFFERENT,
    REJECTED,
    INPUT_INVALIDATED,
    FLOW_NOT_RETRYABLE,
}
