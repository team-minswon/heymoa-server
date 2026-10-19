package com.heymoa.transcription.application.dto

/** 리스를 밀어 본 결과. */
enum class LeaseState {
    /** 아직 내 세션이다. 리스를 밀었다. */
    HELD,

    /** 세션은 열려 있는데 다른 부착이 에포크를 가져갔다. */
    SUPERSEDED,

    /** 세션이 닫혔다 — 회의 종료·워치독·다른 곳의 stop. */
    CLOSED,

    /** 회의 삭제로 세션 행이 사라졌습니다. 남은 버퍼를 다시 저장하지 않습니다. */
    DELETED,
}
