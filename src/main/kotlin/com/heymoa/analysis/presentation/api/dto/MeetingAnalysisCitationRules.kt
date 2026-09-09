package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingRelationJudgment
import io.hypersistence.tsid.TSID

/** 인용 목록의 전송 규칙. 결과 DTO 셋이 같은 것을 같은 코드로 거절한다. */
internal fun citationRules(
    citations: List<String>,
    judgment: MeetingRelationJudgment? = null,
): Array<Pair<MeetingAnalysisRejectReason, Boolean>> = arrayOf(
    MeetingAnalysisRejectReason.CITATION_DUPLICATED to (citations.distinct().size != citations.size),
    MeetingAnalysisRejectReason.CITATION_ID_INVALID to citations.any { !TSID.isValid(it) },
    MeetingAnalysisRejectReason.PROPOSED_WITHOUT_CITATION to
        (judgment == MeetingRelationJudgment.PROPOSED && citations.isEmpty()),
)
