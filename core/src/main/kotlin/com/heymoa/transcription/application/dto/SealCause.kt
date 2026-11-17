package com.heymoa.transcription.application.dto

import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.domain.TranscriptionSessionEndReason

enum class SealCause(val seal: RecordingSeal) {
    STOPPED(RecordingSeal.COMPLETE),

    STOP_INCOMPLETE(RecordingSeal.TRUNCATED),

    ABANDONED(RecordingSeal.TRUNCATED),

    PROTOCOL_ERROR(RecordingSeal.TRUNCATED),

    ENDED_WHILE_RECORDING(RecordingSeal.TRUNCATED),

    SETTLE_TIMEOUT(RecordingSeal.TRUNCATED),
    ;

    val wire: String get() = name.lowercase()

    fun judged(seal: RecordingSeal): SealCause =
        if (this == STOPPED && seal == RecordingSeal.TRUNCATED) STOP_INCOMPLETE else this

    companion object {
        fun closedBy(reason: TranscriptionSessionEndReason?): SealCause =
            if (reason == TranscriptionSessionEndReason.MEETING_ENDED) ENDED_WHILE_RECORDING else ABANDONED
    }
}
