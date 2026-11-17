package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingAnalysisStage

data class MeetingAnalysisRequestCapturedEvent(val noteId: String, val stage: MeetingAnalysisStage)
