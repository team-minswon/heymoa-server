package com.heymoa.diarization.application.dto

data class SpeakerSegmentProjection(
    val segmentId: String,
    val speakerLabel: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    val durationMs: Long get() = endedAtMs - startedAtMs
}
