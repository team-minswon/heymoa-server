package com.heymoa.transcription.application.dto

import java.time.Instant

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

enum class ReconnectReason {
    INITIAL,
    SOCKET_CLOSED,
    NO_RECEIVE,
    SEND_STALLED,
    SERVER_REATTACH,
    BUFFER_FULL,
    STORE_INCOMPLETE,
    ONLINE,

    UNKNOWN,
    ;

    val wire: String get() = name.lowercase()

    companion object {
        fun parse(raw: String?): ReconnectReason {
            if (raw.isNullOrBlank()) return INITIAL
            return entries.firstOrNull { it != UNKNOWN && it.wire == raw } ?: UNKNOWN
        }
    }
}
