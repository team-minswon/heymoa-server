package com.heymoa.agentcontext.application.dto

data class InternalTranscriptUpdateProjection(
    val noteId: String,
    /** 확정 발화가 없으면 `0`. `sequence`가 1부터라 `0`이 「아직 없음」이다. */
    val maxSequence: Long,
    val meetingEnded: Boolean,
)
