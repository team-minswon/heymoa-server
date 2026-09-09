package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import io.hypersistence.tsid.TSID

enum class MeetingReferenceType { ORIGINAL, REVIEW }
enum class MeetingRelationJudgment { PROPOSED, UNCERTAIN }

data class MeetingAnalysisReference(val type: MeetingReferenceType, val id: String, val revision: Long) {
    init {
        if (!TSID.isValid(id) || revision <= 0) throw MeetingAnalysisResultInvalidException()
    }
}

sealed interface MeetingAnalysisResult {
    val references: Set<MeetingAnalysisReference>
    val citations: Set<String>
}
