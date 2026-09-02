package com.heymoa.contextclassification.application.dto

import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** 노트 토픽 발행 대기 run 의 수와 그중 가장 먼저 끝난 시각. 대기가 없으면 시각은 null 이다. */
data class TranscriptAnalysisPublishBacklogProjection @QueryProjection constructor(
    val pending: Long,
    val oldestCompletedAt: Instant?,
)
