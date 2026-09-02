package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.TranscriptAnalysisPublishBacklogProjection
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunResult
import com.heymoa.contextclassification.domain.TranscriptAnalysisRun

interface TranscriptAnalysisRunQueryDao {
    fun findResult(run: TranscriptAnalysisRun): TranscriptAnalysisRunResult

    /** 적용된 run 의 구간. 구간 순. */
    fun findAppliedRanges(noteId: String): List<TranscriptAnalysisRunRangeProjection>

    /** 노트 토픽 발행 대기 run 전체의 수와 최고령. 지표용. */
    fun findPublishBacklog(): TranscriptAnalysisPublishBacklogProjection
}
