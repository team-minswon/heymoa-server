package com.heymoa.transcription.application.dto

import java.time.Instant

/**
 * 브라우저가 connect 헤더로 알린 이번 부착의 사정. **로그와 지표에만 쓴다** — 판정에 쓰지 않는다. 예외는 부착 전 S3 대조를
 * 기다릴지 하나다 — 거짓이어도 durable 이 작아져 브라우저가 더 보낼 뿐이다.
 * 믿을 수 없는 값이라 읽는 쪽(STOMP 컨트롤러)이 범위를 거르고, 못 믿으면 [ReconnectReason.UNKNOWN] 이나 `null` 이다.
 * [socketOpenedAt] 만 이 서버가 잰 값이다 — 이 부착의 WebSocket 이 열린 시각.
 */
data class ReconnectReport(
    val reason: ReconnectReason,
    val disconnectedMs: Long?,
    val pendingChunks: Int?,
    val socketOpenedAt: Instant? = null,
) {
    companion object {
        val INITIAL = ReconnectReport(ReconnectReason.INITIAL, null, null)
    }
}

/** 전선 값은 소문자 이름이다(`socket_closed`). 로그의 `reason=` 도 이 값이다. */
enum class ReconnectReason {
    INITIAL,
    SOCKET_CLOSED,
    NO_RECEIVE,
    SEND_STALLED,
    SERVER_REATTACH,
    BUFFER_FULL,
    STORE_INCOMPLETE,
    ONLINE,

    /** 헤더가 왔는데 모르는 값이다. */
    UNKNOWN,
    ;

    val wire: String get() = name.lowercase()

    companion object {
        /** 없으면 [INITIAL], 모르는 값이면 [UNKNOWN]. */
        fun parse(raw: String?): ReconnectReason {
            if (raw.isNullOrBlank()) return INITIAL
            return entries.firstOrNull { it != UNKNOWN && it.wire == raw } ?: UNKNOWN
        }
    }
}
