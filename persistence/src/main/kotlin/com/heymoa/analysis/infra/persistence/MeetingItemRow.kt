package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingItemKind
import com.querydsl.core.annotations.QueryProjection

data class MeetingItemRow @QueryProjection constructor(
    val itemId: String,
    val kind: MeetingItemKind,
    val content: String,
    val segmentId: String?,
    val segmentText: String?,
    val segmentStartedAtMs: Long?,
)
