package com.heymoa.note.application.dto

import java.time.Instant

data class NoteTimingSnapshot(
    val meetingStartedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    val lastRecordedEndedAt: Instant? = null,
) {
    companion object {
        val EMPTY = NoteTimingSnapshot(null, 0, null)
    }
}
