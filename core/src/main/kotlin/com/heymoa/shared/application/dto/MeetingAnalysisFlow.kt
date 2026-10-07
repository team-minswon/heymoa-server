package com.heymoa.shared.application.dto

import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState

/** 회의 뒤 분석의 흐름 상태와 영역별 진행입니다. 흐름 상태는 요청 A 만 보고, 담당 영역은 영역 진행으로만 드러납니다. */
data class MeetingAnalysisFlow(val status: MeetingAnalysisFlowStatus, val regions: List<Region>) {
    data class Region(val region: MeetingAnalysisRegion, val state: MeetingAnalysisRegionState)
}
