package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.dto.SpeakerTurnProjection
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. 포트에는 [SpeakerTurnProjection] 으로 나간다. */
data class SpeakerTurnRow @QueryProjection constructor(
    val speakerLabel: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    fun toProjection() = SpeakerTurnProjection(speakerLabel, startedAtMs, endedAtMs)
}
