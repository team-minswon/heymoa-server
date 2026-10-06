package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingRegionStatus

/**
 * 보관한 callback 의 SUMMARY 영역. 결과와 결과 판은 성공일 때만 있다. 판 2 면 [agenda], 옛 원문이면 [legacy] 가 결과이고,
 * 옛 원문은 같은 callback 의 회의 안 관계를 [relations] 에 함께 담는다.
 */
data class MeetingSummaryRegion(
    val status: MeetingRegionStatus,
    val resultVersion: String?,
    val agenda: MeetingAgendaSummaryResult?,
    val legacy: MeetingSummaryResult?,
    val relations: List<MeetingTopicRelation>,
) {
    /** 화면이 주제를 가리키는 번호. */
    val topicOrdinals: Set<Int>
        get() = (agenda?.sections?.map { it.ordinal } ?: legacy?.clusters?.map { it.ordinal }).orEmpty().toSet()
}
