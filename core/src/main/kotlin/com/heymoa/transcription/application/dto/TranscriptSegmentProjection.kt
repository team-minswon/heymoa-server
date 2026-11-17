package com.heymoa.transcription.application.dto

data class TranscriptSegmentProjection(
    val segmentId: String,
    val transcriptionSessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val speakerLabel: String?,
    val assignedParticipantId: String?,
)
