package com.heymoa.proposal.infra.persistence

import com.querydsl.core.annotations.QueryProjection

data class CitedSegmentRow @QueryProjection constructor(val segmentId: String, val sequence: Long)
