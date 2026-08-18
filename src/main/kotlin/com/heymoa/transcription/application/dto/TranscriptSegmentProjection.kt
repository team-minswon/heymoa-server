package com.heymoa.transcription.application.dto

import com.querydsl.core.annotations.QueryProjection

data class TranscriptSegmentProjection @QueryProjection constructor(
    val segmentId: String,
    val transcriptionSessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    /** PRO-32 가 회의 뒤에 채운다. 겹침이 0이면 `null`. */
    val speakerLabel: String?,
)
