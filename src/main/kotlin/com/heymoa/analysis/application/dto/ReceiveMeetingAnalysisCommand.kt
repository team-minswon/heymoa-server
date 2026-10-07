package com.heymoa.analysis.application.dto

import com.heymoa.shared.domain.MeetingAnalysisRegion

data class ReceiveMeetingAnalysisCommand(
    val receipt: MeetingAnalysisReceipt,
    val results: Map<MeetingAnalysisRegion, MeetingAnalysisResult>,
    val callbackBody: String,
)
