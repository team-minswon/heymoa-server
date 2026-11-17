package com.heymoa.proposal.domain

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue

/** ai 가 값을 늘려도 요청 전체를 거절하지 않고 [UNKNOWN] 으로 받습니다(요청 DTO 의 `@JsonFormat`). */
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

    UNPROCESSABLE,

    @JsonEnumDefaultValue
    UNKNOWN,
}
