package com.heymoa.proposal.domain

/** apply 거절(422) 의 사유. 오류 응답에는 싣지 않고 로그와 run 행에 남기며, run 조회 응답의 `rejectionReason` 으로 읽는다. */
enum class TranscriptAnalysisRejectReason {
    SEQUENCE_RANGE_INVALID,
    DELTA_COUNT_EXCEEDED,
    SEMANTIC_UNIT_COUNT_EXCEEDED,
    METADATA_TOO_LARGE,
    DELTA_FIELDS_INVALID,
    OPERATION_UNKNOWN,

    TARGET_DUPLICATED,
    TARGET_UNKNOWN,
    TARGET_REVISION_MISMATCH,
    TARGET_NOT_OPEN,
    TARGET_NOT_QUESTION,

    CONTENT_EMPTY,
    CONTENT_LENGTH_EXCEEDED,

    CITATION_COUNT_INVALID,
    CITATION_DUPLICATED,
    CITATION_SEGMENT_UNKNOWN,
    CITATION_SEQUENCE_OUT_OF_BATCH,

    RESULT_COUNT_INVALID,
    RESULT_SEMANTIC_DUPLICATE,

    /** 접수한 뒤 상한 안에 종결되지 않았다. 접수 커밋 뒤 서버가 죽었다 — heymoa-ai 가 같은 구간을 새 run 으로 다시 낸다. */
    RUN_ABANDONED,
}
