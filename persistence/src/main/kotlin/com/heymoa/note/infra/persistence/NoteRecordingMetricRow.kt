package com.heymoa.note.infra.persistence

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NoteRecordingMetricRow @QueryProjection constructor(
    val noteId: String,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val status: TranscriptionSessionStatus,
    val captureSpanSamples: Long?,
    val sampleRate: Int?,
    val endReason: TranscriptionSessionEndReason?,
    val leaseUntil: Instant?,
    val noteOffsetMs: Long?,
)
