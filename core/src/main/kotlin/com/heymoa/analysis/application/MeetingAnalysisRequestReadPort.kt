package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope

/** 보관한 요청 본문에서 콜백을 대조할 범위를 읽는다. 구현은 infra/ai 의 `MeetingAnalysisRequestReader` 다. */
interface MeetingAnalysisRequestReadPort {
    fun read(body: String): MeetingAnalysisInputScope
}
