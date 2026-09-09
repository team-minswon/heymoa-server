package com.heymoa.analysis.application.dto

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisReceipt
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisResult
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus

data class ReceiveMeetingAnalysisCommand(
    val receipt: MeetingAnalysisReceipt,
    val results: Map<MeetingAnalysisRegion, MeetingAnalysisResult>,
    val callbackBody: String,
) {
    init {
        if (receipt.status != MeetingAnalysisStatus.TERMINAL ||
            results.keys !=
            receipt.regions.filter { it.status == MeetingRegionStatus.SUCCEEDED }.map { it.region }.toSet()
        ) {
            throw MeetingAnalysisResultInvalidException()
        }
    }
}
