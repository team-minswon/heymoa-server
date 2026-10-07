package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.domain.MeetingAnalysisStage

/** ai 로 나갈 회의 분석 요청 본문(JSON)을 만든다. JSON 의 모양은 구현이 안다. 구현은 infra/ai 의 `MeetingAnalysisPayloadFactory` 다. */
interface MeetingAnalysisPayloadPort {
    fun create(
        requestId: String,
        source: MeetingAnalysisSource,
        requestedBy: String,
        stage: MeetingAnalysisStage = MeetingAnalysisStage.LEGACY,
    ): String
}
