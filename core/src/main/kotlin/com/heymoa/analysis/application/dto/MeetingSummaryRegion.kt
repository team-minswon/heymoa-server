package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingRegionStatus

data class MeetingSummaryRegion(
    val status: MeetingRegionStatus,
    val resultVersion: String?,
    val agenda: MeetingAgendaSummaryResult?,
    val legacy: MeetingSummaryResult?,
    val relations: List<MeetingTopicRelation>,
) {
    val topicOrdinals: Set<Int>
        get() = when {
            agenda?.settled == true -> (1..agenda.sections.size).toSet()
            agenda != null -> agenda.sections.mapNotNull { it.ordinal }.toSet()
            else -> legacy?.clusters?.map { it.ordinal }.orEmpty().toSet()
        }
}
