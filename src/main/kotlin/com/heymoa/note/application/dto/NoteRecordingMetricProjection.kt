package com.heymoa.note.application.dto

import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NoteRecordingMetricProjection @QueryProjection constructor(
    val noteId: String,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val status: TranscriptionSessionStatus,
    val captureSpanSamples: Long?,
    val sampleRate: Int?,
    val endReason: TranscriptionSessionEndReason?,
    val leaseUntil: Instant?,
)
