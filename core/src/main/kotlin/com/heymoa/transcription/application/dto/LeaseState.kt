package com.heymoa.transcription.application.dto

/** 리스를 밀어 본 결과. */
enum class LeaseState {
    /** 아직 내 세션이다. 리스를 밀었다. */
    HELD,

    /** 세션은 열려 있는데 다른 부착이 에포크를 가져갔다. */
    SUPERSEDED,

    /** 세션이 닫혔다 — 회의 종료·워치독·다른 곳의 stop. */
    CLOSED,
}
