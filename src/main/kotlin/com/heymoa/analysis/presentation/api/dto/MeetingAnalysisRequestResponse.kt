package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingAnalysisRequestResult
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus

/**
 * 재요청 접수. [flowStatus] 는 **요청을 보낸 뒤**의 흐름 상태다.
 *
 * 없는 동안 화면이 다음 상태를 스스로 정해 캐시에 써 넣고 폴링이 따라오기를 기다렸다.
 */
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
