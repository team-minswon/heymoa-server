package com.heymoa.agentcontext.application.dto

import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class InternalTranscriptSegmentProjection @QueryProjection constructor(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    /** 컬럼은 `created_at` 이지만 계약상 의미는 「확정 시각」이다 (APP-451). 소비자의 배치 마감이 여기 걸린다. */
    val finalizedAt: Instant,
    /** PRO-32 가 회의 뒤에 채운다. 실시간에는 항상 `null`. */
    val speakerLabel: String?,
)
