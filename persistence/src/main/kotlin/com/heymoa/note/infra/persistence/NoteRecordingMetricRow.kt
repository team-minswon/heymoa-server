package com.heymoa.note.infra.persistence

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. 포트로 나가지 않고 [NoteQueryDaoImpl] 이 시각·길이 집계로 접는다. */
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
