package com.heymoa.contextclassification.application.dto

import com.querydsl.core.annotations.QueryProjection

data class CitedSegmentProjection @QueryProjection constructor(val segmentId: String, val sequence: Long)
