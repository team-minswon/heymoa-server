package com.heymoa.transcription.application.dto

enum class HandoverCutCause {
    ENDPOINT,

    CAP,

    UNCONFIRMED,

    UNHEARD,

    LEGACY,

    NO_SUCCESSOR,

    SOCKET_CLOSED,

    FROM_DEAD,
    ;

    val wire: String get() = name.lowercase()
}
