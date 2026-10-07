package com.heymoa.diarization.application.dto

import com.querydsl.core.annotations.QueryProjection

/** 화자 패널이 turn 에서 쓰는 전부. 말한 시간을 재는 데만 쓴다 (APP-682). */
data class SpeakerTurnProjection @QueryProjection constructor(
    val speakerLabel: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    val durationMs: Long get() = endedAtMs - startedAtMs
}
