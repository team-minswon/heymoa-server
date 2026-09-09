package com.heymoa.analysis.domain

enum class MeetingReferenceType { ORIGINAL, REVIEW }
enum class MeetingRelationJudgment { PROPOSED, UNCERTAIN }

data class MeetingAnalysisReference(val type: MeetingReferenceType, val id: String, val revision: Long)

sealed interface MeetingAnalysisResult {
    val references: Set<MeetingAnalysisReference>
    val citations: Set<String>
}
