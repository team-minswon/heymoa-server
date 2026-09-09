package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.common.domain.reject
import io.hypersistence.tsid.TSID

enum class MeetingReferenceType { ORIGINAL, REVIEW }
enum class MeetingRelationJudgment { PROPOSED, UNCERTAIN }

data class MeetingAnalysisReference(val type: MeetingReferenceType, val id: String, val revision: Long) {
    init {
        reject("참조 식별자 형식" to !TSID.isValid(id), "참조 판" to (revision <= 0)) {
            MeetingAnalysisResultInvalidException(it)
        }
    }
}

sealed interface MeetingAnalysisResult {
    val references: Set<MeetingAnalysisReference>
    val citations: Set<String>
}

/** 인용 목록의 공통 규칙입니다. 결과 객체들이 같은 이름으로 같은 것을 거절합니다. */
internal fun citationRules(citations: List<String>, judgment: MeetingRelationJudgment? = null) = listOf(
    "인용 중복" to (citations.distinct().size != citations.size),
    "인용 식별자 형식" to citations.any { !TSID.isValid(it) },
    "제안 판정에 인용 없음" to (judgment == MeetingRelationJudgment.PROPOSED && citations.isEmpty()),
)
