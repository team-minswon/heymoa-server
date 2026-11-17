package com.heymoa.proposal.application.dto

import java.time.Instant

/** 노트 토픽 발행 대기 run 의 수와 그중 가장 먼저 끝난 시각입니다. 대기가 없으면 시각은 null 입니다. */
data class TranscriptAnalysisPublishBacklogProjection(val pending: Long, val oldestCompletedAt: Instant?)
