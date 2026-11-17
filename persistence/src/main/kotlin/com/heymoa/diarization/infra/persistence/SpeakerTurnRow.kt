package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.dto.SpeakerTurnProjection
import com.querydsl.core.annotations.QueryProjection

data class SpeakerTurnRow @QueryProjection constructor(
    val speakerLabel: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    fun toProjection() = SpeakerTurnProjection(speakerLabel, startedAtMs, endedAtMs)
}
