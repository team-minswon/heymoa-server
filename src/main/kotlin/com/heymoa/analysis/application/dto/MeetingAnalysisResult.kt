package com.heymoa.analysis.application.dto

/** AI 영역 결과에서 보관 입력과 대조할 참조·인용 집합. */
sealed interface MeetingAnalysisResult {
    val references: Set<MeetingAnalysisReference>
    val citations: Set<String>
}
