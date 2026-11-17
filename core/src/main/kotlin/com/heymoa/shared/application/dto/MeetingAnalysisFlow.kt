package com.heymoa.shared.application.dto

import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState

data class MeetingAnalysisFlow(val status: MeetingAnalysisFlowStatus, val regions: List<Region>) {
    data class Region(val region: MeetingAnalysisRegion, val state: MeetingAnalysisRegionState)
}
