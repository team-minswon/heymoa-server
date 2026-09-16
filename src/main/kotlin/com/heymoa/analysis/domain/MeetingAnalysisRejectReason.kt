package com.heymoa.analysis.domain

/**
 * 회의 분석 결과를 거절하는, 서버가 기대는 불변식. 모양이 깨진 것은 사유 없이 필드 경로로 남는다
 * ([com.heymoa.common.application.exception.AiResultInvalidException]).
 */
enum class MeetingAnalysisRejectReason {
    NOT_TERMINAL,
    RESULT_MISSING,
    REFERENCE_OUT_OF_SCOPE,
    CITATION_OUT_OF_SCOPE,
    ASSIGNMENT_NOT_TASK,
    ASSIGNEE_OUT_OF_SCOPE,
    TARGET_OUT_OF_SCOPE,
    SUMMARY_WITHOUT_RELATIONS,
    SUMMARY_RELATION_UNKNOWN,
}
