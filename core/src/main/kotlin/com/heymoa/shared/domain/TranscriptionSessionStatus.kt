package com.heymoa.shared.domain

enum class TranscriptionSessionStatus {
    READY,
    ACTIVE,
    COMPLETED,
    INTERRUPTED,
    ;

    fun isTerminal(): Boolean = this == COMPLETED || this == INTERRUPTED
}
