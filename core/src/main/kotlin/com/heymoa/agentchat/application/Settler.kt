package com.heymoa.agentchat.application

/**
 * 턴을 굳힌 손. `agentchat.relay.finished` 의 `settler` 라벨이다. 값이 늘면 시리즈가 곱으로 늘므로
 * 새 호출자는 먼저 이 표에 맞는지 본다.
 */
enum class Settler(val wire: String) {
    /** SSE 펌프가 종료 프레임을 보고 굳혔다. */
    PUMP("pump"),

    /** 워치독이 종료 프레임을 정산했거나 타임아웃으로 굳혔다. */
    WATCHDOG("watchdog"),

    /** 사용자가 중지했다. */
    STOP("stop"),

    /** 접수 쪽이 턴 시작 실패를 굳혔다. */
    SEND("send"),
}
