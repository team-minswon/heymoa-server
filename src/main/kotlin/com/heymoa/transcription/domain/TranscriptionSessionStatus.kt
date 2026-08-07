package com.heymoa.transcription.domain

enum class TranscriptionSessionStatus {
    READY,
    ACTIVE,
    COMPLETED,
    INTERRUPTED,
    ;

    /** 더 이상 전이할 수 없는 상태. 완료·중단 처리를 멱등하게 건너뛰는 기준이다. */
    fun isTerminal(): Boolean = this == COMPLETED || this == INTERRUPTED
}
