package com.heymoa.contextclassification.application.dto

data class ProposalViewerProjection(
    val proposals: List<ProposalRevisionProjection>,
    val runs: List<TranscriptAnalysisRunRangeProjection>,
)
