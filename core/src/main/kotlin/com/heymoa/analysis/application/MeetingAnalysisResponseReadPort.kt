package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReceiptPayload

interface MeetingAnalysisResponseReadPort {
    fun received(analysisRequestId: String, body: String): MeetingAnalysisReceiptPayload

    fun stored(callbackBody: String): MeetingAnalysisReceiptPayload
}
