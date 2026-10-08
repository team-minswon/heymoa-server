package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. 포트에는 [SpeakerSegmentProjection] 으로 나간다. */
data class SpeakerSegmentRow @QueryProjection constructor(
    val segmentId: String,
    val speakerLabel: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    fun toProjection() = SpeakerSegmentProjection(segmentId, speakerLabel, startedAtMs, endedAtMs)
}
