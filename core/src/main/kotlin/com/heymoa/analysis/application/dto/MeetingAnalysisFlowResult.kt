package com.heymoa.analysis.application.dto

import com.heymoa.shared.application.dto.MeetingAnalysisFlow

/** 흐름 조회 결과. [retryable] 은 지금 수동 재요청을 보내면 서버가 받아들이는지입니다(입력 준비 전·도는 분석이면 false). */
data class MeetingAnalysisFlowResult(val flow: MeetingAnalysisFlow, val retryable: Boolean)
