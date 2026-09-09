package com.heymoa.analysis.application.dto

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisReceipt
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisResult
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.common.domain.reject

data class ReceiveMeetingAnalysisCommand(
    val receipt: MeetingAnalysisReceipt,
    val results: Map<MeetingAnalysisRegion, MeetingAnalysisResult>,
    val callbackBody: String,
)
