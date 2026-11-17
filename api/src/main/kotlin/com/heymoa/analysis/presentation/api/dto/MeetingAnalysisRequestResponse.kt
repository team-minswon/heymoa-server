package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingAnalysisRequestResult
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus

/** [flowStatus] 는 요청을 보낸 뒤의 흐름 상태입니다. */
data class MeetingAnalysisRequestResponse(
    val noteId: String,
    val requestId: String,
    val flowStatus: MeetingAnalysisFlowStatus,
) {
    companion object {
        fun from(noteId: String, result: MeetingAnalysisRequestResult) =
            MeetingAnalysisRequestResponse(noteId, result.requestId, result.flowStatus)
    }
}
