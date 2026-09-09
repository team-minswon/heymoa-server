package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRegionStatus

data class MeetingRegionReceipt(
    val region: MeetingAnalysisRegion,
    val status: MeetingRegionStatus,
    val resultVersion: String?,
    val error: MeetingRegionError?,
)
