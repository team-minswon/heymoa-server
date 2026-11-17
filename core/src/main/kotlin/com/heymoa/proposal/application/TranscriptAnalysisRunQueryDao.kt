package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.TranscriptAnalysisPublishBacklogProjection
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunResult
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.shared.application.dto.TranscriptAnalysisRunRangeProjection

interface TranscriptAnalysisRunQueryDao {
    fun findResult(run: TranscriptAnalysisRun): TranscriptAnalysisRunResult

    fun findAppliedRanges(noteId: String): List<TranscriptAnalysisRunRangeProjection>

    fun findPublishBacklog(): TranscriptAnalysisPublishBacklogProjection
}
