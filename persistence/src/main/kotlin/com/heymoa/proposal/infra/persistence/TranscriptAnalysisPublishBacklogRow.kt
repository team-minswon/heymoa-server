package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.dto.TranscriptAnalysisPublishBacklogProjection
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class TranscriptAnalysisPublishBacklogRow @QueryProjection constructor(
    val pending: Long,
    val oldestCompletedAt: Instant?,
) {
    fun toProjection(): TranscriptAnalysisPublishBacklogProjection =
        TranscriptAnalysisPublishBacklogProjection(pending, oldestCompletedAt)
}
