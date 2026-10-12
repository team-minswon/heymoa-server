package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingRegionStatus

/**
 * 보관한 callback 의 SUMMARY 영역입니다. 결과와 결과 판은 성공일 때만 있습니다. 판 2 면 [agenda], 옛 원문이면 [legacy] 가
 * 결과이고, 옛 원문은 같은 callback 의 회의 안 관계를 [relations] 에 함께 담습니다.
 */
data class MeetingSummaryRegion(
    val status: MeetingRegionStatus,
    val resultVersion: String?,
    val agenda: MeetingAgendaSummaryResult?,
    val legacy: MeetingSummaryResult?,
    val relations: List<MeetingTopicRelation>,
) {
    /** 화면이 주제를 가리킬 때 쓰는 번호입니다. 안건 확정 요약은 섹션(= 안건 행) 순서대로 1부터입니다. */
    val topicOrdinals: Set<Int>
        get() = when {
            agenda?.settled == true -> (1..agenda.sections.size).toSet()
            agenda != null -> agenda.sections.mapNotNull { it.ordinal }.toSet()
            else -> legacy?.clusters?.map { it.ordinal }.orEmpty().toSet()
        }
}
