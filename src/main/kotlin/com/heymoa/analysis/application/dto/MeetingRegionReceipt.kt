package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion

data class MeetingRegionReceipt(val region: MeetingAnalysisRegion, val status: MeetingRegionStatus)
