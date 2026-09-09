package com.heymoa.analysis.domain

/** 회의 안 관계 분석(RELATIONS)이 지금 검토본 판을 입력으로 성공했는가. READY 가 아니면 승인 근거가 되지 않는다. */
enum class MeetingRelationsReadiness {
    READY,
    ANALYSIS_MISSING,
    ANALYSIS_PENDING,
    REVIEW_STALE,
    RELATIONS_NOT_SUCCEEDED,
}
