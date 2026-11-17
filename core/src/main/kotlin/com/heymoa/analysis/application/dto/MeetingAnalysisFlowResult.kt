package com.heymoa.analysis.application.dto

import com.heymoa.shared.application.dto.MeetingAnalysisFlow

data class MeetingAnalysisFlowResult(val flow: MeetingAnalysisFlow, val retryable: Boolean)
