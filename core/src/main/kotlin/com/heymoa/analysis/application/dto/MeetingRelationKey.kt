package com.heymoa.analysis.application.dto

data class MeetingRelationKey(
    val source: MeetingAnalysisReference,
    val target: MeetingAnalysisReference,
    val kind: String,
) {
    val references: List<MeetingAnalysisReference>
        get() = listOf(source, target)
}
