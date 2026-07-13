package com.heymoa.transcription.application.dto

import com.querydsl.core.annotations.QueryProjection

data class TranscriptSegmentProjection @QueryProjection constructor(
    val segmentId: String,
    val transcriptionSessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long?,
    val endedAtMs: Long?,
)
