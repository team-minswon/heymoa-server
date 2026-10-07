package com.heymoa.proposal.application.dto

import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.application.dto.TranscriptAnalysisRunRangeProjection

data class ProposalViewerProjection(
    val proposals: List<ProposalRevisionProjection>,
    val runs: List<TranscriptAnalysisRunRangeProjection>,
)
