package com.heymoa.transcription.application.dto

data class PersistTranscriptSegmentCommand(
    val sessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
)
