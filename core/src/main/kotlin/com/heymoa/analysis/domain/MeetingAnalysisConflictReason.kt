package com.heymoa.analysis.domain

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

    INPUT_NOT_READY,
}
