package com.heymoa.proposal.infra.persistence

import com.querydsl.core.annotations.QueryProjection

data class SegmentTimeRow @QueryProjection constructor(val sequence: Long, val startedAtMs: Long, val endedAtMs: Long)
