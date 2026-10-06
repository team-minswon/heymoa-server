package com.heymoa.analysis.domain

/** 회의 분석 요청 · 콜백 본문의 모양 판. 판이 없는 본문은 옛 모양이다. */
object MeetingAnalysisSchema {
    const val V2 = 2

    /** 옛 모양 요청이 늘 요청하던 영역. 영역 enum 에 값이 늘어도 옛 요청은 이 셋이다. */
    val LEGACY_REGIONS =
        listOf(MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegion.EVALUATION, MeetingAnalysisRegion.SUMMARY)
}
