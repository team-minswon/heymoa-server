package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.TranscriptAnalysisPublishBacklogProjection
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunResult
import com.heymoa.proposal.domain.TranscriptAnalysisRun

interface TranscriptAnalysisRunQueryDao {
    fun findResult(run: TranscriptAnalysisRun): TranscriptAnalysisRunResult

    /** 적용된 run 의 구간. 구간 순. */
    fun findAppliedRanges(noteId: String): List<TranscriptAnalysisRunRangeProjection>

    /** 노트 토픽 발행 대기 run 전체의 수와 최고령. 지표용. */
    fun findPublishBacklog(): TranscriptAnalysisPublishBacklogProjection
}
