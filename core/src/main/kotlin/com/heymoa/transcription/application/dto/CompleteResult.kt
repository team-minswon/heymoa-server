package com.heymoa.transcription.application.dto

/** stop 이 세션을 완료하려 한 결과. 지표는 [COMPLETED] 만 센다 — 이미 닫혔으면 닫은 쪽이 셌다 (APP-755). */
enum class CompleteResult {
    /** 이번 호출이 ACTIVE 를 COMPLETED 로 바꿨다. */
    COMPLETED,

    /** 이미 끝난 세션이거나 회의가 끝났다. 할 일이 없다. */
    ALREADY_CLOSED,

    /** 더 새 부착이 주인이다. */
    SUPERSEDED,
}
