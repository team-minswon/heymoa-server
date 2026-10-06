package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingAnalysisStage

/** 회의 분석 요청을 보관했습니다. 판 2 요청 A 의 보관 커밋은 요청 B 의 계기 중 하나입니다. */
data class MeetingAnalysisRequestCapturedEvent(val noteId: String, val stage: MeetingAnalysisStage)
