package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.dto.TranscriptAnalysisPublishBacklogProjection
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. 포트에는 [TranscriptAnalysisPublishBacklogProjection] 으로 나간다. */
data class TranscriptAnalysisPublishBacklogRow @QueryProjection constructor(
    val pending: Long,
    val oldestCompletedAt: Instant?,
) {
    fun toProjection(): TranscriptAnalysisPublishBacklogProjection =
        TranscriptAnalysisPublishBacklogProjection(pending, oldestCompletedAt)
}
