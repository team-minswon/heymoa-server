package com.heymoa.analysis.presentation.api.dto

import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState

data class MeetingAnalysisFlowResponse(
    val noteId: String,
    val status: MeetingAnalysisFlowStatus,
    val regions: List<RegionResponse>,
) {
    data class RegionResponse(val region: MeetingAnalysisRegion, val status: MeetingAnalysisRegionState)

    companion object {
        fun from(noteId: String, flow: MeetingAnalysisFlow) = MeetingAnalysisFlowResponse(
            noteId,
            flow.status,
            flow.regions.map { RegionResponse(it.region, it.state) },
        )
    }
}
