package com.heymoa.analysis.domain

enum class MeetingAnalysisRejectReason {
    NOT_TERMINAL,
    RESULT_MISSING,
    REFERENCE_OUT_OF_SCOPE,
    CITATION_OUT_OF_SCOPE,
    ASSIGNMENT_NOT_TASK,
    ASSIGNEE_OUT_OF_SCOPE,
    TARGET_OUT_OF_SCOPE,
}
