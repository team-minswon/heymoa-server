package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.ProposalViewerProjection

data class ProposalsResponse(
    val proposals: List<ProposalRevisionResponse>,
    val runs: List<TranscriptAnalysisRunRangeResponse>,
) {
    companion object {
        fun from(projection: ProposalViewerProjection) = ProposalsResponse(
            proposals = projection.proposals.map(ProposalRevisionResponse::from),
            runs = projection.runs.map(TranscriptAnalysisRunRangeResponse::from),
        )
    }
}
