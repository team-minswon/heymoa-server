package com.heymoa.analysis.domain

import com.heymoa.shared.domain.MeetingAnalysisRegion

/** 회의 분석 요청과 콜백 본문의 모양 판입니다. 판이 없는 본문은 옛 모양입니다. */
object MeetingAnalysisSchema {
    const val V2 = 2

    /** 옛 모양 요청이 늘 요청하던 영역입니다. 영역 enum 에 값이 늘어도 옛 요청은 이 셋입니다. */
    val LEGACY_REGIONS =
        listOf(MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegion.EVALUATION, MeetingAnalysisRegion.SUMMARY)
}
