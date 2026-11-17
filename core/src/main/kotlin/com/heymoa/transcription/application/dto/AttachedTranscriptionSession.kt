package com.heymoa.transcription.application.dto

import com.heymoa.shared.application.Traffic
import java.time.Instant

data class AttachedTranscriptionSession(
    val sessionId: String,
    val noteId: String,
    val epoch: Int,
    val noteOffsetMs: Long,
    val durableThroughSeq: Int,
    val captureOriginSamples: Long?,
    val transcribedThroughMs: Long? = null,
    val startedAt: Instant? = null,
    val handoverFromEpoch: Int? = null,
    val traffic: Traffic = Traffic.USER,
    val stopping: Boolean = false,
)
