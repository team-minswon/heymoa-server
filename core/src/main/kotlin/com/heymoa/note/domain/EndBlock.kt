package com.heymoa.note.domain

/** 회의 종료를 막는 사유. */
enum class EndBlock {
    ALREADY_ENDED,
    NOT_STARTED,
    RECORDING,
}
