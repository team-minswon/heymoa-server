package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus

data class MeetingAnalysisFlowResponse(val noteId: String, val status: MeetingAnalysisFlowStatus)
