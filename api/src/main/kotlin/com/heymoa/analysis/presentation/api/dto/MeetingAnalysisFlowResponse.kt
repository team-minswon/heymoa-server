package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingAnalysisFlowResult
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState

data class MeetingAnalysisFlowResponse(
    val noteId: String,
    val status: MeetingAnalysisFlowStatus,
    val regions: List<RegionResponse>,
    val retryable: Boolean,
) {
    data class RegionResponse(val region: MeetingAnalysisRegion, val status: MeetingAnalysisRegionState)

    companion object {
        fun from(noteId: String, result: MeetingAnalysisFlowResult) = MeetingAnalysisFlowResponse(
            noteId,
            result.flow.status,
            result.flow.regions.map { RegionResponse(it.region, it.state) },
            result.retryable,
        )
    }
}
