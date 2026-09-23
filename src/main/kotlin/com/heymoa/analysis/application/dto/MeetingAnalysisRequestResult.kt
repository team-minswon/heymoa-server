package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus

/** 재요청의 결과. [flowStatus] 는 **요청을 보낸 뒤**의 상태다 — 화면이 그것을 추측하지 않게 싣는다. */
data class MeetingAnalysisRequestResult(val requestId: String, val flowStatus: MeetingAnalysisFlowStatus)
