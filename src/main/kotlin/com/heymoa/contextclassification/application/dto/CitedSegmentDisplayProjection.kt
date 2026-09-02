package com.heymoa.contextclassification.application.dto

import com.querydsl.core.annotations.QueryProjection

data class CitedSegmentDisplayProjection @QueryProjection constructor(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
)
