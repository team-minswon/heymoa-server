package com.heymoa.note.application.dto

import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NoteRecordingMetricProjection @QueryProjection constructor(
    val noteId: String,
    val startedAt: Instant?,
    val endedAt: Instant?,
)
