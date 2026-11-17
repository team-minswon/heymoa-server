package com.heymoa.analysis.application.dto

sealed interface MeetingAnalysisResult {
    val references: Set<MeetingAnalysisReference>
    val citations: Set<String>
}
