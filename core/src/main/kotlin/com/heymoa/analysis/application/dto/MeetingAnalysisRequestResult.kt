package com.heymoa.analysis.application.dto

import com.heymoa.shared.domain.MeetingAnalysisFlowStatus

data class MeetingAnalysisRequestResult(val requestId: String, val flowStatus: MeetingAnalysisFlowStatus)
