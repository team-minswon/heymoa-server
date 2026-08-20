package com.heymoa.agentcontext.application.dto

import com.querydsl.core.annotations.QueryProjection

data class InternalTranscriptUpdateProjection @QueryProjection constructor(
    val noteId: String,
    /** 확정 발화가 없으면 `0`. `sequence`가 1부터라 `0`이 「아직 없음」이다. */
    val maxSequence: Long,
    val meetingEnded: Boolean,
)
