package com.heymoa.agentcontext.application.dto

import java.time.Instant

data class InternalTranscriptSegmentProjection(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    /** 컬럼은 `created_at` 이지만 계약상 의미는 확정 시각입니다. 소비자의 배치 마감이 여기 걸립니다. */
    val finalizedAt: Instant,
    val speakerLabel: String?,
    val assignedParticipantId: String? = null,
)
