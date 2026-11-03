package com.heymoa.proposal.domain

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue

/** 기록용이다. ai 가 값을 늘려도 요청 전체를 거절하지 않고 [UNKNOWN] 으로 받는다(요청 DTO 의 `@JsonFormat`). */
enum class TranscriptAnalysisDropReason {
    SCHEMA_INVALID,
    UNKNOWN_LINE,
    INVALID_LINE_SOURCE,
    UNKNOWN_ORDINAL,
    CLOSED_TARGET,
    INVALID_TARGET_KIND,
    INVALID_TARGET_REVISION,
    DUPLICATE_TARGET,
    INVALID_EVIDENCE_ROLE,
    OPERATION_INVARIANT,
    SEMANTIC_UNIT_LIMIT,
    AGENDA_OUT_OF_WINDOW,
    SCREENED_ANSWER,
    SCREENED_JUDGE,
    SCREENED_PRECISION,

    /** ai 가 그 구간을 분석하지 못해(제공자 차단·반복 실패) 변경 없이 닫았다. 회의 분석이 그 구간에서 멈추지 않게 한다. */
    UNPROCESSABLE,

    @JsonEnumDefaultValue
    UNKNOWN,
}
